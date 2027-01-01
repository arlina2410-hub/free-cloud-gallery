package com.fcg.core.telegramtdlib

import com.fcg.core.security.AesGcmSecretStore
import com.fcg.core.security.SafeLogger
import com.fcg.core.security.SecretBytes
import com.fcg.core.security.SecretStoreException
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.AuthStatus
import com.fcg.core.telegramapi.AuthUnavailableReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.TdApi
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns one TDLib client lifecycle, encrypted database key, auth-state projection and the small
 * amount of asynchronous state FCG needs for uploads (final send results, chat/topic caches).
 *
 * All sensitive input (phone/code/password, api hash, database key, session paths) is confined to
 * this class and the native client; it is never logged or returned.
 */
internal class TdlibSession(
    private val credentials: TdlibCredentials,
    private val storage: TdlibStorageConfig,
    private val secretStore: AesGcmSecretStore,
    private val clientFactory: TdlibClientFactory,
    private val logger: SafeLogger? = null,
    private val secureRandom: SecureRandom = SecureRandom(),
    private val downloadTimeoutMillis: Long = DEFAULT_DOWNLOAD_TIMEOUT_MILLIS,
    private val downloadPollIntervalMillis: Long = FILE_POLL_INTERVAL_MILLIS,
) {
    init {
        require(downloadTimeoutMillis > 0) { "downloadTimeoutMillis must be positive" }
        require(downloadPollIntervalMillis > 0) { "downloadPollIntervalMillis must be positive" }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    private val configureMutex = Mutex()
    private val meMutex = Mutex()

    @Volatile
    private var client: TdlibClient? = null

    @Volatile
    private var configured: Boolean = false

    @Volatile
    private var authorizationInProgress: Boolean = false

    @Volatile
    private var me: TdApi.User? = null

    private val authFlow = MutableStateFlow<TdApi.AuthorizationState?>(null)
    private val chats = ConcurrentHashMap<Long, TdApi.Chat>()
    private val supergroups = ConcurrentHashMap<Long, TdApi.Supergroup>()
    private val savedTopics = ConcurrentHashMap<Long, TdApi.SavedMessagesTopic>()

    internal val approvedRoots = TdlibApprovedFileRoots(
        storage.filesDirectory,
        storage.databaseDirectory,
        staleDirectories = listOf(storage.stagingDirectory),
    )

    private val sendLock = Any()
    private val pendingSends = HashMap<Long, CompletableDeferred<SendOutcome>>()
    private val completedSends = LinkedHashMap<Long, SendOutcome>()

    private sealed interface SendOutcome {
        data class Success(val message: TdApi.Message) : SendOutcome
        data class Failure(val error: TdApi.Error, val retryAfterSeconds: Long?) : SendOutcome
    }

    val isAuthorizationInProgress: Boolean
        get() = authorizationInProgress

    fun markAuthorizationInProgress(value: Boolean) {
        authorizationInProgress = value
    }

    fun currentAuthState(): TdApi.AuthorizationState? = authFlow.value

    suspend fun ensureStarted() {
        lifecycleMutex.withLock {
            if (client != null) return
            val created = try {
                clientFactory.create(::onUpdate)
            } catch (e: Throwable) {
                throw TdlibUnavailableException("TDLib client could not be created", e)
            }
            client = created
            configured = false
            try {
                var state = requestOn(created, TdApi.GetAuthorizationState()) as? TdApi.AuthorizationState
                if (state == null) {
                    throw TdlibUnavailableException("TDLib returned no authorization state")
                }
                if (state is TdApi.AuthorizationStateWaitTdlibParameters) {
                    configure(created)
                    state = awaitAuthorizationState(created)
                    if (state is TdApi.AuthorizationStateWaitTdlibParameters) {
                        state = withTimeoutOrNull(PARAMETERS_TIMEOUT_MILLIS) {
                            authFlow.filterNotNull().first {
                                it !is TdApi.AuthorizationStateWaitTdlibParameters
                            }
                        } ?: state
                    }
                }
                applyAuthState(state)
            } catch (e: Throwable) {
                client = null
                configured = false
                try {
                    created.close()
                } catch (_: Throwable) {
                    // Best effort; the failed client is discarded below.
                }
                try {
                    created.destroy()
                } catch (_: Throwable) {
                    // Best effort; the failed client is discarded below.
                }
                throw e
            }
        }
    }

    private suspend fun awaitAuthorizationState(active: TdlibClient): TdApi.AuthorizationState {
        repeat(PARAMETERS_STATE_RETRIES) {
            val state = requestOn(active, TdApi.GetAuthorizationState()) as? TdApi.AuthorizationState
                ?: throw TdlibUnavailableException("TDLib returned no authorization state")
            if (state !is TdApi.AuthorizationStateWaitTdlibParameters) return state
            delay(PARAMETERS_STATE_RETRY_MILLIS)
        }
        return requestOn(active, TdApi.GetAuthorizationState()) as? TdApi.AuthorizationState
            ?: throw TdlibUnavailableException("TDLib returned no authorization state")
    }

    suspend fun request(function: TdApi.Function<*>): TdApi.Object {
        val active = client ?: throw TdlibUnavailableException("TDLib client is not started")
        return requestOn(active, function)
    }

    suspend fun status(): AuthStatus {
        val state = authFlow.value
            ?: return AuthStatus(
                state = AuthFlowState.UNAVAILABLE,
                safeDetail = "The Telegram session is not initialized",
                unavailableReason = AuthUnavailableReason.NOT_INITIALIZED,
            )
        return when (state) {
            is TdApi.AuthorizationStateReady -> AuthStatus(
                state = AuthFlowState.CONNECTED,
                accountRef = me?.id?.toString(),
            )
            is TdApi.AuthorizationStateWaitPhoneNumber -> AuthStatus(
                state = if (authorizationInProgress) AuthFlowState.WAITING_PHONE_NUMBER else AuthFlowState.DISCONNECTED,
            )
            is TdApi.AuthorizationStateWaitEmailAddress -> AuthStatus(
                state = AuthFlowState.WAITING_EMAIL_ADDRESS,
                safeDetail = "Telegram email address required",
            )
            is TdApi.AuthorizationStateWaitEmailCode -> AuthStatus(
                state = AuthFlowState.WAITING_EMAIL_CODE,
                safeDetail = "Telegram email verification code required",
            )
            is TdApi.AuthorizationStateWaitCode -> AuthStatus(
                state = AuthFlowState.WAITING_CODE,
                safeDetail = "Telegram verification code required",
            )
            is TdApi.AuthorizationStateWaitPassword -> AuthStatus(
                state = AuthFlowState.WAITING_PASSWORD,
                safeDetail = "Telegram two-step verification password required",
            )
            is TdApi.AuthorizationStateWaitRegistration -> AuthStatus(
                state = AuthFlowState.UNAVAILABLE,
                safeDetail = "This phone number is not registered with Telegram; FCG does not create new Telegram accounts",
                unavailableReason = AuthUnavailableReason.ACCOUNT_NOT_REGISTERED,
            )
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> AuthStatus(
                state = AuthFlowState.UNAVAILABLE,
                safeDetail = "Telegram requested QR confirmation on another device; use phone number sign-in",
                unavailableReason = AuthUnavailableReason.QR_CONFIRMATION_REQUIRED,
            )
            is TdApi.AuthorizationStateWaitPremiumPurchase -> AuthStatus(
                state = AuthFlowState.UNAVAILABLE,
                safeDetail = "Telegram requested a Premium purchase to continue sign-in; FCG does not require or initiate Telegram Premium purchases",
                unavailableReason = AuthUnavailableReason.PREMIUM_PURCHASE_REQUIRED,
            )
            is TdApi.AuthorizationStateLoggingOut,
            is TdApi.AuthorizationStateClosing,
            is TdApi.AuthorizationStateClosed,
            -> AuthStatus(state = AuthFlowState.DISCONNECTED)
            is TdApi.AuthorizationStateWaitTdlibParameters -> AuthStatus(
                state = AuthFlowState.UNAVAILABLE,
                safeDetail = "The Telegram session is initializing",
                unavailableReason = AuthUnavailableReason.INITIALIZING,
            )
            else -> AuthStatus(
                state = AuthFlowState.UNAVAILABLE,
                safeDetail = "This Telegram authorization step is not supported by FCG",
                unavailableReason = AuthUnavailableReason.UNSUPPORTED_STATE,
            )
        }
    }

    suspend fun awaitAuthChange(previous: TdApi.AuthorizationState, timeoutMillis: Long = 90_000): TdApi.AuthorizationState {
        val previousConstructor = previous.getConstructor()
        return withTimeout(timeoutMillis) {
            authFlow.filterNotNull().first { it.getConstructor() != previousConstructor }
        }
    }

    suspend fun awaitDisconnectedOrClosed(timeoutMillis: Long = 30_000) {
        withTimeoutOrNull(timeoutMillis) {
            authFlow.filterNotNull().first {
                it is TdApi.AuthorizationStateWaitPhoneNumber ||
                    it is TdApi.AuthorizationStateClosed ||
                    it is TdApi.AuthorizationStateClosing
            }
        }
    }

    suspend fun getMe(): TdApi.User {
        me?.let { return it }
        return meMutex.withLock {
            me?.let { return@withLock it }
            val user = request(TdApi.GetMe()) as? TdApi.User
                ?: throw TdlibUnavailableException("Telegram account identity is unavailable")
            me = user
            user
        }
    }

    suspend fun getChat(chatId: Long): TdApi.Chat {
        chats[chatId]?.let { return it }
        val chat = request(TdApi.GetChat(chatId)) as? TdApi.Chat
            ?: throw TdlibUnavailableException("Telegram chat is unavailable")
        chats[chatId] = chat
        return chat
    }

    suspend fun getSupergroup(supergroupId: Long): TdApi.Supergroup {
        supergroups[supergroupId]?.let { return it }
        val supergroup = request(TdApi.GetSupergroup(supergroupId)) as? TdApi.Supergroup
            ?: throw TdlibUnavailableException("Telegram supergroup is unavailable")
        supergroups[supergroupId] = supergroup
        return supergroup
    }

    suspend fun getChatMember(chatId: Long, userId: Long): TdApi.ChatMember {
        val member = request(TdApi.GetChatMember(chatId, TdApi.MessageSenderUser(userId))) as? TdApi.ChatMember
            ?: throw TdlibUnavailableException("Telegram chat membership is unavailable")
        return member
    }

    suspend fun listChatIds(): Set<Long> {
        val ids = LinkedHashSet<Long>()
        ids += chats.keys
        val lists = listOf(
            "main" to TdApi.ChatListMain(),
            "archive" to TdApi.ChatListArchive(),
        )
        for ((label, list) in lists) {
            try {
                loadChatIdsFromList(label, list, ids)
                TdlibDiagnostics.stage(logger, "chat_list_$label", "ok")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Throwable) {
                TdlibDiagnostics.stage(logger, "chat_list_$label", "failed", e)
                if (TdlibErrors.isSessionAuthFailure(e)) throw e
                // A single chat-list failure must not hide Saved Messages or the other list.
            }
        }
        return ids
    }

    private suspend fun loadChatIdsFromList(
        label: String,
        list: TdApi.ChatList,
        ids: MutableSet<Long>,
    ) {
        var lastSize = -1
        var noProgress = 0
        var page = 0
        var loadExhausted = false
        while (page < MAX_LOAD_CHAT_PAGES) {
            page++
            if (!loadExhausted) {
                try {
                    request(TdApi.LoadChats(list, LOAD_CHATS_PAGE_SIZE))
                } catch (e: Throwable) {
                    if (TdlibErrors.isNotFound(e)) {
                        // LoadChats returns not-found once the list is fully loaded or absent.
                        // The cached GetChats result is still useful, so query it below.
                        loadExhausted = true
                        TdlibDiagnostics.stage(logger, "chat_list_${label}_load", "not_found")
                    } else {
                        throw e
                    }
                }
            }
            val loaded = try {
                request(TdApi.GetChats(list, GET_CHATS_LIMIT)) as? TdApi.Chats
            } catch (e: Throwable) {
                if (TdlibErrors.isNotFound(e)) null else throw e
            }
            if (loaded != null) {
                ids += loaded.chatIds.toList()
            }
            ids += chats.keys
            if (loadExhausted) break
            if (ids.size == lastSize) {
                noProgress++
                if (noProgress >= 3) break
            } else {
                lastSize = ids.size
                noProgress = 0
            }
        }
    }

    suspend fun loadSavedMessagesTopics(): List<TdApi.SavedMessagesTopic> {
        var noProgress = 0
        var lastSize = -1
        var page = 0
        while (page < MAX_TOPIC_LOAD_PAGES) {
            page++
            val loaded = try {
                request(TdApi.LoadSavedMessagesTopics(TOPIC_LOAD_LIMIT))
                true
            } catch (e: Throwable) {
                if (TdlibErrors.isNotFound(e)) break
                throw e
            }
            if (!loaded) break
            if (savedTopics.size == lastSize) {
                noProgress++
                if (noProgress >= 3) break
            } else {
                lastSize = savedTopics.size
                noProgress = 0
            }
        }
        return savedTopics.values.sortedByDescending { it.order }
    }

    fun resolveApprovedDownload(rawPath: String?): TdlibResolvedPath = approvedRoots.resolve(rawPath)

    suspend fun downloadFile(fileId: Int, timeoutMillis: Long = downloadTimeoutMillis): TdApi.File {
        val initial = request(TdApi.GetFile(fileId)) as? TdApi.File
            ?: throw TdlibUnavailableException("Telegram file metadata is unavailable")
        if (initial.local?.isDownloadingCompleted == true) {
            when (val resolved = approvedRoots.resolve(initial.local?.path)) {
                is TdlibResolvedPath.Approved -> return initial
                is TdlibResolvedPath.Rejected -> {
                    TdlibDiagnostics.download(
                        logger,
                        "download_file",
                        "local_path_rejected",
                        resolved.reason.name,
                    )
                    if (!isRecoverableRejectedPath(initial, resolved.reason)) return initial
                }
            }
        }
        // A completed local location can be stale (for example TDLib's upload staging file was
        // removed after sending) or missing from FCG's approved storage roots. Ask TDLib to
        // download again; TDLib rechecks the local location asynchronously and re-fetches from the
        // server when the stale file is missing. While TDLib still reports a recoverable stale
        // path, keep polling within the bounded timeout; a clearly unsafe path is returned at once
        // so the gateway rejects it.
        val response = request(TdApi.DownloadFile(fileId, DOWNLOAD_PRIORITY, 0, 0, false))
        if (response is TdApi.File && response.local?.isDownloadingCompleted == true) {
            when (val resolved = approvedRoots.resolve(response.local?.path)) {
                is TdlibResolvedPath.Approved -> return response
                is TdlibResolvedPath.Rejected -> {
                    TdlibDiagnostics.download(
                        logger,
                        "download_file",
                        "local_path_rejected",
                        resolved.reason.name,
                    )
                    if (!isRecoverableRejectedPath(response, resolved.reason)) return response
                }
            }
        }
        var lastCompleted: TdApi.File? = null
        val completed = withTimeoutOrNull<TdApi.File>(timeoutMillis) {
            while (true) {
                val current = request(TdApi.GetFile(fileId)) as? TdApi.File
                    ?: throw TdlibUnavailableException("Telegram file metadata is unavailable")
                if (current.local?.isDownloadingCompleted == true) {
                    when (val resolved = approvedRoots.resolve(current.local?.path)) {
                        is TdlibResolvedPath.Approved -> return@withTimeoutOrNull current
                        is TdlibResolvedPath.Rejected -> {
                            lastCompleted = current
                            if (!isRecoverableRejectedPath(current, resolved.reason)) {
                                return@withTimeoutOrNull current
                            }
                        }
                    }
                }
                delay(downloadPollIntervalMillis)
            }
            @Suppress("UNREACHABLE_CODE")
            throw TdlibTimeoutException("Telegram download did not complete")
        }
        return completed ?: lastCompleted ?: throw TdlibTimeoutException("Telegram download did not complete")
    }

    private fun isRecoverableRejectedPath(file: TdApi.File, reason: TdlibPathRejection): Boolean {
        val rawPath = file.local?.path
        return when (reason) {
            TdlibPathRejection.MISSING,
            TdlibPathRejection.BLANK,
            -> true
            TdlibPathRejection.OUTSIDE_APP_STORAGE -> approvedRoots.isInsideStaleDirectory(rawPath)
            TdlibPathRejection.NOT_ABSOLUTE,
            TdlibPathRejection.TRAVERSAL,
            TdlibPathRejection.SYMLINK,
            TdlibPathRejection.NOT_REGULAR_FILE,
            -> false
        }
    }

    suspend fun awaitSendResult(
        temporaryMessageId: Long,
        timeoutMillis: Long = SEND_TIMEOUT_MILLIS,
    ): TdApi.Message {
        val deferred = CompletableDeferred<SendOutcome>()
        val immediate = synchronized(sendLock) {
            val completed = completedSends.remove(temporaryMessageId)
            if (completed == null) {
                pendingSends[temporaryMessageId] = deferred
            }
            completed
        }
        if (immediate != null) return outcomeToMessage(immediate)
        return try {
            val outcome = withTimeout(timeoutMillis) { deferred.await() }
            outcomeToMessage(outcome)
        } finally {
            synchronized(sendLock) {
                pendingSends.remove(temporaryMessageId, deferred)
            }
        }
    }

    suspend fun resetLocalSession(deleteLocalData: Boolean) {
        lifecycleMutex.withLock {
            val active = client
            client = null
            configured = false
            authorizationInProgress = false
            me = null
            chats.clear()
            supergroups.clear()
            savedTopics.clear()
            synchronized(sendLock) {
                pendingSends.clear()
                completedSends.clear()
            }
            if (active != null) {
                try {
                    active.close()
                    withTimeoutOrNull(CLOSE_TIMEOUT_MILLIS) {
                        authFlow.filterNotNull().first { it is TdApi.AuthorizationStateClosed }
                    }
                } catch (_: Throwable) {
                    // The local cleanup below is the security-critical part.
                }
                try {
                    active.destroy()
                } catch (_: Throwable) {
                    // Best effort after Close.
                }
            }
            authFlow.value = null
            if (deleteLocalData) {
                var cleanupFailure: Throwable? = null
                try {
                    deleteDirectoryOrThrow(storage.databaseDirectory)
                } catch (e: Throwable) {
                    cleanupFailure = e
                }
                try {
                    deleteDirectoryOrThrow(storage.filesDirectory)
                } catch (e: Throwable) {
                    if (cleanupFailure == null) cleanupFailure = e
                }
                try {
                    secretStore.deleteSecret(DB_KEY_ALIAS)
                } catch (e: SecretStoreException) {
                    if (cleanupFailure == null) {
                        cleanupFailure = TdlibConfigurationException(
                            "Secure Telegram session key could not be deleted",
                            e,
                        )
                    }
                }
                if (cleanupFailure != null) {
                    throw TdlibConfigurationException(
                        "Local Telegram session data could not be fully removed",
                        cleanupFailure,
                    )
                }
            }
        }
    }

    fun shutdown() {
        scope.cancel()
    }

    private suspend fun configure(active: TdlibClient) {
        configureMutex.withLock {
            if (configured) return
            val key = try {
                getOrCreateDatabaseKey()
            } catch (e: TdlibConfigurationException) {
                throw e
            } catch (e: Throwable) {
                throw TdlibConfigurationException("Secure Telegram session key is unavailable", e)
            }
            try {
                active.request(
                    TdApi.SetTdlibParameters(
                        false,
                        storage.databaseDirectory.absolutePath,
                        storage.filesDirectory.absolutePath,
                        key,
                        true,
                        true,
                        true,
                        false,
                        credentials.apiId,
                        credentials.apiHash,
                        "en",
                        storage.deviceModel,
                        storage.systemVersion,
                        storage.applicationVersion,
                    ),
                )
                configured = true
            } finally {
                SecretBytes.zeroize(key)
            }
        }
    }

    private suspend fun getOrCreateDatabaseKey(): ByteArray {
        val existing = secretStore.getSecret(DB_KEY_ALIAS)
        if (existing != null) {
            if (existing.size != DB_KEY_BYTES) {
                SecretBytes.zeroize(existing)
                throw TdlibConfigurationException("Stored Telegram session key has an invalid length")
            }
            return existing
        }
        // A session database whose key is no longer available cannot be decrypted; remove the
        // orphaned local data so a fresh encrypted session can be created safely.
        if (storage.databaseDirectory.exists() && !storage.databaseDirectory.deleteRecursively()) {
            throw TdlibConfigurationException("Orphaned Telegram session data could not be removed")
        }
        if (storage.filesDirectory.exists() && !storage.filesDirectory.deleteRecursively()) {
            throw TdlibConfigurationException("Orphaned Telegram session data could not be removed")
        }
        val generated = ByteArray(DB_KEY_BYTES)
        secureRandom.nextBytes(generated)
        try {
            secretStore.putSecret(DB_KEY_ALIAS, generated)
        } catch (e: Throwable) {
            SecretBytes.zeroize(generated)
            throw TdlibConfigurationException("Secure Telegram session key could not be stored", e)
        }
        return generated
    }

    private suspend fun requestOn(active: TdlibClient, function: TdApi.Function<*>): TdApi.Object =
        try {
            active.request(function)
        } catch (e: TdlibRequestException) {
            throw e
        } catch (e: TdlibUnavailableException) {
            throw e
        } catch (e: TdlibTransportException) {
            throw e
        } catch (e: Throwable) {
            throw TdlibTransportException(e)
        }

    private fun onUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateAuthorizationState -> applyAuthState(update.authorizationState)
            is TdApi.UpdateNewChat -> chats[update.chat.id] = update.chat
            is TdApi.UpdateSupergroup -> supergroups[update.supergroup.id] = update.supergroup
            is TdApi.UpdateSavedMessagesTopic -> savedTopics[update.topic.id] = update.topic
            is TdApi.UpdateMessageSendSucceeded -> completeSend(
                update.oldMessageId,
                SendOutcome.Success(update.message),
            )
            is TdApi.UpdateMessageSendFailed -> completeSend(
                update.oldMessageId,
                SendOutcome.Failure(update.error, retryAfterFrom(update.message)),
            )
            is TdApi.UpdateDeleteMessages -> {
                for (messageId in update.messageIds) {
                    completeSend(
                        messageId,
                        SendOutcome.Failure(TdApi.Error(404, "Message not found"), null),
                    )
                }
            }
            else -> Unit
        }
    }

    private fun applyAuthState(state: TdApi.AuthorizationState) {
        val wasReady = authFlow.value is TdApi.AuthorizationStateReady
        authFlow.value = state
        when (state) {
            is TdApi.AuthorizationStateReady -> {
                authorizationInProgress = false
                if (!wasReady) {
                    me = null
                    scope.launch {
                        try {
                            getMe()
                        } catch (_: Throwable) {
                            // authStatus may legitimately have no accountRef yet.
                        }
                    }
                }
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                // Keep the in-progress flag so the UI can continue the explicit authorization flow.
            }
            is TdApi.AuthorizationStateWaitEmailAddress,
            is TdApi.AuthorizationStateWaitEmailCode,
            is TdApi.AuthorizationStateWaitCode,
            is TdApi.AuthorizationStateWaitPassword,
            -> authorizationInProgress = true
            is TdApi.AuthorizationStateClosed -> authorizationInProgress = false
            else -> Unit
        }
    }

    private fun completeSend(messageId: Long, outcome: SendOutcome) {
        val waiter = synchronized(sendLock) {
            val pending = pendingSends.remove(messageId)
            if (pending == null) {
                completedSends[messageId] = outcome
                while (completedSends.size > MAX_COMPLETED_SENDS) {
                    val first = completedSends.keys.firstOrNull() ?: break
                    completedSends.remove(first)
                }
            }
            pending
        }
        waiter?.complete(outcome)
    }

    private fun outcomeToMessage(outcome: SendOutcome): TdApi.Message = when (outcome) {
        is SendOutcome.Success -> outcome.message
        is SendOutcome.Failure -> throw TdlibSendException(outcome.error, outcome.retryAfterSeconds)
    }

    private fun retryAfterFrom(message: TdApi.Message?): Long? {
        val failed = message?.sendingState as? TdApi.MessageSendingStateFailed ?: return null
        val seconds = failed.retryAfter
        return if (seconds > 0) seconds.toLong() else null
    }

    private fun deleteDirectoryOrThrow(directory: File) {
        if (!directory.exists()) return
        if (!directory.deleteRecursively() && directory.exists()) {
            throw TdlibConfigurationException("Local Telegram session data could not be removed")
        }
    }

    internal companion object {
        const val DB_KEY_ALIAS = "tdlib_database_key_v1"
        const val DB_KEY_BYTES = 32
        const val LOAD_CHATS_PAGE_SIZE = 100
        const val GET_CHATS_LIMIT = 1_000
        const val MAX_LOAD_CHAT_PAGES = 100
        const val TOPIC_LOAD_LIMIT = 100
        const val MAX_TOPIC_LOAD_PAGES = 50
        const val DOWNLOAD_PRIORITY = 1
        const val FILE_POLL_INTERVAL_MILLIS = 500L
        const val DEFAULT_DOWNLOAD_TIMEOUT_MILLIS = 60L * 60L * 1_000L
        const val SEND_TIMEOUT_MILLIS = 60L * 60L * 1_000L
        const val CLOSE_TIMEOUT_MILLIS = 10_000L
        const val PARAMETERS_TIMEOUT_MILLIS = 10_000L
        const val PARAMETERS_STATE_RETRIES = 5
        const val PARAMETERS_STATE_RETRY_MILLIS = 100L
        const val MAX_COMPLETED_SENDS = 128
    }
}
