package com.fcg.core.telegramtdlib

import com.fcg.core.model.ArchiveMarkerCodec
import com.fcg.core.model.BackupDestination
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationCapabilities
import com.fcg.core.model.DestinationId
import com.fcg.core.model.DestinationKind
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.RemoteFileMetadata
import com.fcg.core.model.RemoteReference
import com.fcg.core.model.RemoteThumbnailInfo
import com.fcg.core.model.StableIds
import com.fcg.core.security.AesGcmSecretStore
import com.fcg.core.security.SafeLogger
import com.fcg.core.telegramapi.ArchivePage
import com.fcg.core.telegramapi.ArchiveRemoteItem
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.AuthStatus
import com.fcg.core.telegramapi.ContentStreamProvider
import com.fcg.core.telegramapi.DownloadReceipt
import com.fcg.core.telegramapi.GatewayError
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.RemoteAvailabilityStatus
import com.fcg.core.telegramapi.RemoteUploadReceipt
import com.fcg.core.telegramapi.RemoteUploadRequest
import com.fcg.core.telegramapi.TelegramGateway
import com.fcg.core.telegramapi.ThumbnailReceipt
import kotlinx.coroutines.CancellationException
import org.drinkless.tdlib.TdApi
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Live Telegram user-account gateway backed by TDLib.
 *
 * Product boundaries enforced here:
 * - only Saved Messages and private channels (no public username) are eligible destinations;
 * - posting/membership rights are verified before an upload;
 * - originals are staged and verified before being sent as documents, never compressed or split;
 * - confirmation requires a final server message with the exact FCG marker/token caption;
 * - downloads are copied from TDLib's app-private cache and re-hashed by the caller;
 * - remote deletion is explicit and never touches local media.
 *
 * The API hash is a build-time application identifier and is extractable from the APK. User session
 * material is protected by the TDLib database key in the Android Keystore; nothing sensitive is
 * logged or persisted by this class.
 */
class TdlibTelegramGateway internal constructor(
    credentials: TdlibCredentials,
    private val storage: TdlibStorageConfig,
    secretStore: AesGcmSecretStore,
    clientFactory: TdlibClientFactory,
    private val logger: SafeLogger? = null,
    downloadTimeoutMillis: Long = TdlibSession.DEFAULT_DOWNLOAD_TIMEOUT_MILLIS,
    downloadPollIntervalMillis: Long = TdlibSession.FILE_POLL_INTERVAL_MILLIS,
) : TelegramGateway {
    constructor(
        credentials: TdlibCredentials,
        storage: TdlibStorageConfig,
        secretStore: AesGcmSecretStore,
    ) : this(credentials, storage, secretStore, RealTdlibClientFactory, null)

    constructor(
        credentials: TdlibCredentials,
        storage: TdlibStorageConfig,
        secretStore: AesGcmSecretStore,
        logger: SafeLogger?,
    ) : this(credentials, storage, secretStore, RealTdlibClientFactory, logger)

    private val session = TdlibSession(
        credentials = credentials,
        storage = storage,
        secretStore = secretStore,
        clientFactory = clientFactory,
        logger = logger,
        downloadTimeoutMillis = downloadTimeoutMillis,
        downloadPollIntervalMillis = downloadPollIntervalMillis,
    )
    private val stager = TdlibUploadStager(storage.stagingDirectory).also {
        it.cleanupOrphanedUploads()
    }

    fun close() {
        session.shutdown()
    }

    override suspend fun authStatus(): GatewayResult<AuthStatus> = guarded {
        session.ensureStarted()
        GatewayResult.Success(session.status())
    }

    override suspend fun beginAuthorization(): GatewayResult<AuthStatus> = guarded {
        session.ensureStarted()
        if (session.currentAuthState() is TdApi.AuthorizationStateClosed) {
            session.resetLocalSession(deleteLocalData = false)
            session.ensureStarted()
        }
        when (session.currentAuthState()) {
            is TdApi.AuthorizationStateReady -> GatewayResult.Success(session.status())
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                session.markAuthorizationInProgress(true)
                GatewayResult.Success(session.status())
            }
            is TdApi.AuthorizationStateWaitEmailAddress,
            is TdApi.AuthorizationStateWaitEmailCode,
            is TdApi.AuthorizationStateWaitCode,
            is TdApi.AuthorizationStateWaitPassword,
            -> GatewayResult.Success(session.status())
            else -> authFailure("Telegram authorization cannot continue in this state")
        }
    }

    override suspend fun submitPhoneNumber(phoneNumber: String): GatewayResult<AuthStatus> = guarded {
        val phone = validatePhone(phoneNumber)
        session.ensureStarted()
        if (session.currentAuthState() !is TdApi.AuthorizationStateWaitPhoneNumber ||
            !session.isAuthorizationInProgress
        ) {
            return@guarded authFailure("Authorization is not waiting for a phone number")
        }
        val previous = session.currentAuthState()
            ?: return@guarded authFailure("Authorization is not initialized")
        session.request(
            TdApi.SetAuthenticationPhoneNumber(
                phone,
                TdApi.PhoneNumberAuthenticationSettings(false, false, false, false, false, null, emptyArray()),
            ),
        )
        session.awaitAuthChange(previous)
        GatewayResult.Success(session.status())
    }

    override suspend fun submitEmailAddress(emailAddress: String): GatewayResult<AuthStatus> = guarded {
        val email = validateEmailAddress(emailAddress)
        session.ensureStarted()
        if (session.currentAuthState() !is TdApi.AuthorizationStateWaitEmailAddress) {
            return@guarded authFailure("Authorization is not waiting for an email address")
        }
        val previous = session.currentAuthState()
            ?: return@guarded authFailure("Authorization is not initialized")
        session.request(TdApi.SetAuthenticationEmailAddress(email))
        session.awaitAuthChange(previous)
        GatewayResult.Success(session.status())
    }

    override suspend fun submitEmailCode(code: String): GatewayResult<AuthStatus> = guarded {
        val safeCode = validateCode(code)
        session.ensureStarted()
        if (session.currentAuthState() !is TdApi.AuthorizationStateWaitEmailCode) {
            return@guarded authFailure("Authorization is not waiting for an email code")
        }
        val previous = session.currentAuthState()
            ?: return@guarded authFailure("Authorization is not initialized")
        session.request(TdApi.CheckAuthenticationEmailCode(TdApi.EmailAddressAuthenticationCode(safeCode)))
        session.awaitAuthChange(previous)
        GatewayResult.Success(session.status())
    }

    override suspend fun submitVerificationCode(code: String): GatewayResult<AuthStatus> = guarded {
        val safeCode = validateCode(code)
        session.ensureStarted()
        if (session.currentAuthState() !is TdApi.AuthorizationStateWaitCode) {
            return@guarded authFailure("Authorization is not waiting for a verification code")
        }
        val previous = session.currentAuthState()
            ?: return@guarded authFailure("Authorization is not initialized")
        session.request(TdApi.CheckAuthenticationCode(safeCode))
        session.awaitAuthChange(previous)
        GatewayResult.Success(session.status())
    }

    override suspend fun submitPassword(password: String): GatewayResult<AuthStatus> = guarded {
        validatePassword(password)
        session.ensureStarted()
        if (session.currentAuthState() !is TdApi.AuthorizationStateWaitPassword) {
            return@guarded authFailure("Authorization is not waiting for a password")
        }
        val previous = session.currentAuthState()
            ?: return@guarded authFailure("Authorization is not initialized")
        session.request(TdApi.CheckAuthenticationPassword(password))
        session.awaitAuthChange(previous)
        GatewayResult.Success(session.status())
    }

    override suspend fun cancelAuthorization(): GatewayResult<AuthStatus> = guarded {
        session.ensureStarted()
        if (session.currentAuthState() is TdApi.AuthorizationStateReady) {
            return@guarded GatewayResult.Success(session.status())
        }
        session.markAuthorizationInProgress(false)
        session.resetLocalSession(deleteLocalData = true)
        GatewayResult.Success(AuthStatus(AuthFlowState.CANCELLED))
    }

    override suspend fun logout(): GatewayResult<AuthStatus> = guarded {
        session.ensureStarted()
        if (session.currentAuthState() !is TdApi.AuthorizationStateReady) {
            session.resetLocalSession(deleteLocalData = true)
            return@guarded GatewayResult.Success(AuthStatus(AuthFlowState.DISCONNECTED))
        }
        var remoteLogoutRequested = false
        try {
            session.request(TdApi.LogOut())
            remoteLogoutRequested = true
            session.awaitDisconnectedOrClosed()
        } catch (_: Throwable) {
            // Local session data is cleared below even if Telegram could not be reached.
        } finally {
            session.markAuthorizationInProgress(false)
            session.resetLocalSession(deleteLocalData = true)
        }
        GatewayResult.Success(
            AuthStatus(
                state = AuthFlowState.DISCONNECTED,
                safeDetail = if (remoteLogoutRequested) {
                    "Local Telegram session cleared; remote media was not deleted"
                } else {
                    "Local Telegram session cleared; remote logout could not be confirmed"
                },
            ),
        )
    }

    override suspend fun listDestinations(): GatewayResult<List<BackupDestination>> = guarded {
        ensureConnected()
        GatewayResult.Success(listDestinationsInternal())
    }

    override suspend fun verifyDestination(destinationId: DestinationId): GatewayResult<BackupDestination> = guarded {
        ensureConnected()
        val destination = listDestinationsInternal().firstOrNull { it.id == destinationId }
            ?: return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.DESTINATION_UNAVAILABLE,
                    safeDetail = "The selected Telegram destination is not available",
                ),
            )
        GatewayResult.Success(destination)
    }

    override suspend fun uploadOriginal(
        request: RemoteUploadRequest,
        onProgress: (bytesTransferred: Long) -> Unit,
    ): GatewayResult<RemoteUploadReceipt> = guarded {
        ensureConnected()
        val destination = resolveDestination(request.destinationId, request.destinationPeerId)
        if (!destination.membershipConfirmed || !destination.canPost ||
            !destination.capabilities.canUploadOriginal ||
            destination.availability != DestinationAvailability.AVAILABLE
        ) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.DESTINATION_UNAVAILABLE,
                    safeDetail = "The selected Telegram destination cannot accept uploads",
                ),
            )
        }
        val maxUpload = destination.capabilities.maxUploadBytes
        if (maxUpload == null) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.CAPABILITY_UNKNOWN,
                    safeDetail = "Telegram's per-file upload limit could not be verified",
                ),
            )
        }
        if (request.sizeBytes > maxUpload) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.FILE_TOO_LARGE,
                    safeDetail = "The original exceeds Telegram's per-file limit; it was not modified",
                ),
            )
        }
        val formattedCaption = TdlibCaption.formatted(request.marker, request.clientToken)
            ?: return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                    safeDetail = "The FCG archive marker or client token cannot be represented safely",
                ),
            )
        val staged = try {
            stager.stage(
                displayName = request.originalDisplayName,
                declaredSizeBytes = request.sizeBytes,
                declaredSha256 = request.sha256,
                content = request.content,
                onProgress = onProgress,
            )
        } catch (e: TdlibStagingException) {
            return@guarded GatewayResult.Failure(GatewayError(e.category, safeDetail = e.message))
        }
        try {
            val chatId = parseChatId(request.destinationPeerId)
            val inputThumbnail = request.thumbnail?.let { preview ->
                val file = stager.stageThumbnail(staged, preview)
                if (file == null) {
                    TdlibDiagnostics.stage(logger, "upload_thumbnail", "skipped")
                    null
                } else {
                    TdApi.InputThumbnail(
                        TdApi.InputFileLocal(file.absolutePath),
                        preview.width,
                        preview.height,
                    )
                }
            }
            val temporary = session.request(
                TdApi.SendMessage(
                    chatId,
                    null,
                    null,
                    TdApi.MessageSendOptions(null, true, false, false, false, 0, false, null, 0, 0, false),
                    null,
                    TdApi.InputMessageDocument(
                        TdApi.InputDocument(
                            TdApi.InputFileLocal(staged.file.absolutePath),
                            inputThumbnail,
                            false,
                        ),
                        formattedCaption,
                    ),
                ),
            ) as? TdApi.Message
                ?: return@guarded GatewayResult.Failure(
                    GatewayError(
                        category = ErrorCategory.TRANSIENT_SERVICE,
                        safeDetail = "Telegram did not return a pending message for the upload",
                    ),
                )
            val immediateFailure = temporary.sendingState as? TdApi.MessageSendingStateFailed
            if (immediateFailure != null) {
                throw TdlibSendException(immediateFailure.error, retryAfterSeconds(immediateFailure))
            }
            val sent = session.awaitSendResult(temporary.id)
            if (sent.chatId != chatId) {
                return@guarded integrityFailure("Telegram confirmed an item in a different conversation")
            }
            val document = sent.content as? TdApi.MessageDocument
                ?: return@guarded integrityFailure("Telegram confirmed an item without a document")
            val actualCaption = document.caption?.text
            if (!TdlibCaption.containsExactToken(actualCaption, request.clientToken) ||
                TdlibCaption.markerFrom(actualCaption) != request.marker
            ) {
                return@guarded integrityFailure("The confirmed remote item did not preserve the FCG marker/token")
            }
            val file = document.document.document
            val actualSize = file.size.takeIf { it > 0 }
            if (actualSize != null && actualSize != request.sizeBytes) {
                return@guarded integrityFailure("The confirmed remote document size differs from the original")
            }
            val reference = RemoteReference(
                destinationId = request.destinationId,
                remotePeerId = chatId.toString(),
                remoteMessageId = sent.id.toString(),
                remoteFileReference = file.id.toString(),
                remoteFileSizeBytes = actualSize,
            )
            onProgress(request.sizeBytes)
            GatewayResult.Success(
                RemoteUploadReceipt(
                    reference = reference,
                    remoteMetadata = RemoteFileMetadata(sizeBytes = actualSize),
                    storedMarker = request.marker,
                ),
            )
        } finally {
            stager.cleanup(staged)
        }
    }

    override suspend fun findByClientToken(
        destinationId: DestinationId,
        remotePeerId: String,
        clientToken: String,
    ): GatewayResult<RemoteUploadReceipt?> = guarded {
        ensureConnected()
        resolveDestination(destinationId, remotePeerId)
        if (clientToken.isBlank() || clientToken.length > 160 ||
            clientToken.any { it.code < 0x20 || it.code == 0x7f }
        ) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                    safeDetail = "The FCG client token is invalid",
                ),
            )
        }
        val chatId = parseChatId(remotePeerId)
        val found = searchByToken(chatId, destinationId, clientToken)
            ?: findByTokenInHistory(chatId, destinationId, clientToken)
        GatewayResult.Success(found)
    }

    override suspend fun downloadOriginal(
        reference: RemoteReference,
        sink: OutputStream,
        onProgress: (bytesTransferred: Long) -> Unit,
    ): GatewayResult<DownloadReceipt> = guarded {
        ensureConnected()
        val chatId = parseChatId(reference.remotePeerId)
        val messageId = parseMessageId(reference.remoteMessageId)
        val message = try {
            session.request(TdApi.GetMessage(chatId, messageId)) as? TdApi.Message
        } catch (e: Throwable) {
            if (TdlibErrors.isNotFound(e)) {
                return@guarded GatewayResult.Failure(
                    GatewayError(
                        category = ErrorCategory.REMOTE_UNAVAILABLE,
                        safeDetail = "The remote backup is no longer available",
                    ),
                )
            }
            throw e
        } ?: return@guarded GatewayResult.Failure(
            GatewayError(
                category = ErrorCategory.REMOTE_UNAVAILABLE,
                safeDetail = "The remote backup is no longer available",
            ),
        )
        val document = message.content as? TdApi.MessageDocument
            ?: return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.REMOTE_UNAVAILABLE,
                    safeDetail = "The remote item no longer contains the backed-up document",
                ),
            )
        val file = document.document.document
        val storedFileReference = reference.remoteFileReference?.takeIf { it.isNotBlank() }
            ?: return@guarded integrityFailure("The stored remote file reference is missing")
        if (file.id <= 0) {
            return@guarded integrityFailure("The remote document has no valid Telegram file identifier")
        }
        if (file.id.toString() != storedFileReference) {
            return@guarded integrityFailure("The remote document file identifier no longer matches the stored reference")
        }
        val expectedSize = reference.remoteFileSizeBytes
        if (file.size < 0) {
            return@guarded integrityFailure("Telegram reported an invalid remote document size")
        }
        if (expectedSize != null && file.size != expectedSize) {
            return@guarded integrityFailure("The remote document size no longer matches the stored reference")
        }
        val downloaded = session.downloadFile(file.id)
        val resolved = resolveDownloadedFile(downloaded, STAGE_DOWNLOAD_ORIGINAL)
        val candidate = when (resolved) {
            is ResolvedDownload.Approved -> resolved.file
            is ResolvedDownload.Rejected -> return@guarded GatewayResult.Failure(resolved.error)
        }
        val localSize = try {
            candidate.length()
        } catch (_: Exception) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.TRANSIENT_SERVICE,
                    safeDetail = "The downloaded Telegram file could not be read",
                ),
            )
        }
        if ((expectedSize != null && localSize != expectedSize) ||
            (file.size > 0 && localSize != file.size) ||
            (downloaded.size > 0 && localSize != downloaded.size)
        ) {
            return@guarded integrityFailure("The downloaded file size differs from Telegram's document metadata")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            candidate.inputStream().use { input ->
                val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    sink.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    total += read
                    onProgress(total)
                }
            }
        } catch (_: Exception) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.TRANSIENT_SERVICE,
                    safeDetail = "The downloaded Telegram file could not be read",
                ),
            )
        }
        if (expectedSize != null && total != expectedSize) {
            return@guarded integrityFailure("The downloaded byte count differs from the stored reference")
        }
        if (file.size > 0 && total != file.size) {
            return@guarded integrityFailure("The downloaded byte count differs from Telegram's document size")
        }
        if (downloaded.size > 0 && total != downloaded.size) {
            return@guarded integrityFailure("The downloaded byte count differs from Telegram's file size")
        }
        val sha256 = digest.digest().joinToString(separator = "") { byte ->
            String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff)
        }
        GatewayResult.Success(DownloadReceipt(bytesWritten = total, sha256 = sha256))
    }

    override suspend fun downloadThumbnail(
        reference: RemoteReference,
        sink: OutputStream,
        onProgress: (bytesTransferred: Long) -> Unit,
    ): GatewayResult<ThumbnailReceipt> = guarded {
        ensureConnected()
        val chatId = parseChatId(reference.remotePeerId)
        val messageId = parseMessageId(reference.remoteMessageId)
        val message = try {
            session.request(TdApi.GetMessage(chatId, messageId)) as? TdApi.Message
        } catch (e: Throwable) {
            if (TdlibErrors.isNotFound(e)) {
                return@guarded GatewayResult.Failure(
                    GatewayError(
                        category = ErrorCategory.REMOTE_UNAVAILABLE,
                        safeDetail = "The remote backup is no longer available",
                    ),
                )
            }
            throw e
        } ?: return@guarded GatewayResult.Failure(
            GatewayError(
                category = ErrorCategory.REMOTE_UNAVAILABLE,
                safeDetail = "The remote backup is no longer available",
            ),
        )
        val document = message.content as? TdApi.MessageDocument
            ?: return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                    safeDetail = "The remote item has no downloadable preview",
                ),
            )
        val storedFileReference = reference.remoteFileReference?.takeIf { it.isNotBlank() }
            ?: return@guarded integrityFailure("The stored remote file reference is missing")
        val originalFile = document.document.document
        if (originalFile.id <= 0) {
            return@guarded integrityFailure("The remote document has no valid Telegram file identifier")
        }
        if (originalFile.id.toString() != storedFileReference) {
            return@guarded integrityFailure("The remote document file identifier no longer matches the stored reference")
        }
        val thumbnail = document.document.thumbnail
        val thumbnailFile = thumbnail?.file
        if (thumbnail == null || thumbnailFile == null || thumbnailFile.id <= 0) {
            // Older or provider-generated items may carry only an inline minithumbnail. It is a
            // separate small preview payload, never the original document, and can be returned
            // without any TDLib file download.
            val inline = document.document.minithumbnail
            if (inline != null && inline.data.isNotEmpty() && inline.width > 0 && inline.height > 0) {
                if (inline.data.size > MAX_THUMBNAIL_DOWNLOAD_BYTES) {
                    return@guarded GatewayResult.Failure(
                        GatewayError(
                            category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                            safeDetail = "The remote preview exceeds FCG's preview size limit",
                        ),
                    )
                }
                val inlineMime = sniffImageMime(inline.data)
                    ?: return@guarded GatewayResult.Failure(
                        GatewayError(
                            category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                            safeDetail = "The remote preview is not a supported image",
                        ),
                    )
                sink.write(inline.data)
                onProgress(inline.data.size.toLong())
                return@guarded GatewayResult.Success(
                    ThumbnailReceipt(
                        bytesWritten = inline.data.size.toLong(),
                        mimeType = inlineMime,
                        width = inline.width,
                        height = inline.height,
                        sha256 = sha256Hex(inline.data),
                    ),
                )
            }
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                    safeDetail = "The remote item has no downloadable preview",
                ),
            )
        }
        if (thumbnailFile.id == originalFile.id) {
            return@guarded integrityFailure("The remote preview resolves to the original document")
        }
        if (thumbnailFile.size > MAX_THUMBNAIL_DOWNLOAD_BYTES) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                    safeDetail = "The remote preview exceeds FCG's preview size limit",
                ),
            )
        }
        val downloaded = try {
            // Only the thumbnail file identifier is ever passed to TDLib's download API.
            session.downloadFile(thumbnailFile.id)
        } catch (e: Throwable) {
            if (TdlibErrors.isNotFound(e)) {
                return@guarded GatewayResult.Failure(
                    GatewayError(
                        category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                        safeDetail = "The remote preview is no longer available",
                    ),
                )
            }
            throw e
        }
        val resolved = resolveDownloadedFile(downloaded, STAGE_DOWNLOAD_THUMBNAIL)
        val candidate = when (resolved) {
            is ResolvedDownload.Approved -> resolved.file
            is ResolvedDownload.Rejected -> return@guarded GatewayResult.Failure(resolved.error)
        }
        val localSize = try {
            candidate.length()
        } catch (_: Exception) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.TRANSIENT_SERVICE,
                    safeDetail = "The downloaded Telegram preview could not be read",
                ),
            )
        }
        if (localSize > MAX_THUMBNAIL_DOWNLOAD_BYTES) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                    safeDetail = "The remote preview exceeds FCG's preview size limit",
                ),
            )
        }
        if ((thumbnailFile.size > 0 && localSize != thumbnailFile.size) ||
            (downloaded.size > 0 && localSize != downloaded.size)
        ) {
            return@guarded integrityFailure("The downloaded preview size differs from Telegram's thumbnail metadata")
        }
        val sniffedMime = try {
            candidate.inputStream().use { input ->
                val header = ByteArray(IMAGE_SNIFF_BYTES)
                var read = 0
                while (read < header.size) {
                    val count = input.read(header, read, header.size - read)
                    if (count < 0) break
                    if (count == 0) continue
                    read += count
                }
                sniffImageMime(if (read == header.size) header else header.copyOf(read))
            }
        } catch (_: Exception) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.TRANSIENT_SERVICE,
                    safeDetail = "The downloaded Telegram preview could not be read",
                ),
            )
        } ?: return@guarded GatewayResult.Failure(
            GatewayError(
                category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                safeDetail = "The remote preview is not a supported image",
            ),
        )
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        var tooLarge = false
        try {
            candidate.inputStream().use { input ->
                val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    if (total + read > MAX_THUMBNAIL_DOWNLOAD_BYTES) {
                        tooLarge = true
                        break
                    }
                    sink.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    total += read
                    onProgress(total)
                }
            }
        } catch (_: Exception) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.TRANSIENT_SERVICE,
                    safeDetail = "The downloaded Telegram preview could not be read",
                ),
            )
        }
        if (tooLarge) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                    safeDetail = "The remote preview exceeds FCG's preview size limit",
                ),
            )
        }
        if (thumbnailFile.size > 0 && total != thumbnailFile.size) {
            return@guarded integrityFailure("The downloaded preview size differs from Telegram's thumbnail size")
        }
        if (downloaded.size > 0 && total != downloaded.size) {
            return@guarded integrityFailure("The downloaded preview size differs from Telegram's file size")
        }
        if (total <= 0) {
            return@guarded GatewayResult.Failure(
                GatewayError(
                    category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                    safeDetail = "The remote item has no downloadable preview",
                ),
            )
        }
        val sha256 = digest.digest().joinToString(separator = "") { byte ->
            String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff)
        }
        GatewayResult.Success(
            ThumbnailReceipt(
                bytesWritten = total,
                mimeType = sniffedMime,
                width = thumbnail.width.takeIf { it > 0 },
                height = thumbnail.height.takeIf { it > 0 },
                sha256 = sha256,
            ),
        )
    }

    override suspend fun enumerateDestination(
        destinationId: DestinationId,
        pageToken: String?,
    ): GatewayResult<ArchivePage> = guarded {
        ensureConnected()
        val destination = resolveDestinationById(destinationId)
        val chat = session.getChat(parseChatId(destination.remotePeerId))
        val cursor = ArchiveCursor.parse(pageToken, chat.id)
        val savedMessages = destination.kind == DestinationKind.SAVED_MESSAGES
        when (cursor) {
            is ArchiveCursor.Root -> {
                val page = historyPage(destinationId, chat.id, cursor.fromMessageId)
                val oldest = page.messages.lastOrNull()?.id
                val next = when {
                    page.messages.isEmpty() -> if (savedMessages && chat.viewAsTopics) {
                        ArchiveCursor.TopicsStart(chat.id).encode()
                    } else {
                        null
                    }
                    oldest != null && oldest != cursor.fromMessageId ->
                        ArchiveCursor.Root(chat.id, oldest).encode()
                    else -> null
                }
                GatewayResult.Success(ArchivePage(page.items, next))
            }
            is ArchiveCursor.TopicsStart -> {
                if (!savedMessages || !chat.viewAsTopics) {
                    return@guarded GatewayResult.Success(ArchivePage(emptyList(), null))
                }
                val topics = session.loadSavedMessagesTopics()
                var index = 0
                while (index < topics.size) {
                    val page = topicPage(destinationId, topics[index].id, 0L)
                    if (page.messages.isNotEmpty()) {
                        val oldest = page.messages.last().id
                        return@guarded GatewayResult.Success(
                            ArchivePage(
                                page.items,
                                ArchiveCursor.Topic(chat.id, index, oldest).encode(),
                            ),
                        )
                    }
                    index++
                }
                GatewayResult.Success(ArchivePage(emptyList(), null))
            }
            is ArchiveCursor.Topic -> {
                if (!savedMessages || !chat.viewAsTopics) {
                    return@guarded GatewayResult.Success(ArchivePage(emptyList(), null))
                }
                val topics = session.loadSavedMessagesTopics()
                var index = cursor.index
                var from = cursor.fromMessageId
                while (index < topics.size) {
                    val topic = topics[index]
                    val page = topicPage(destinationId, topic.id, from)
                    if (page.messages.isNotEmpty()) {
                        val oldest = page.messages.last().id
                        val next = if (oldest == from) {
                            ArchiveCursor.Topic(chat.id, index + 1, 0L).encode()
                        } else {
                            ArchiveCursor.Topic(chat.id, index, oldest).encode()
                        }
                        return@guarded GatewayResult.Success(ArchivePage(page.items, next))
                    }
                    index++
                    from = 0L
                }
                GatewayResult.Success(ArchivePage(emptyList(), null))
            }
        }
    }

    override suspend fun deleteRemote(reference: RemoteReference): GatewayResult<Unit> = guarded {
        ensureConnected()
        val chatId = parseChatId(reference.remotePeerId)
        val messageId = parseMessageId(reference.remoteMessageId)
        val me = session.getMe()
        val chat = session.getChat(chatId)
        val revoke = !(chat.type is TdApi.ChatTypePrivate &&
            (chat.type as TdApi.ChatTypePrivate).userId == me.id)
        try {
            session.request(TdApi.DeleteMessages(chatId, longArrayOf(messageId), revoke))
            GatewayResult.Success(Unit)
        } catch (e: Throwable) {
            if (TdlibErrors.isNotFound(e)) {
                GatewayResult.Failure(
                    GatewayError(
                        category = ErrorCategory.REMOTE_UNAVAILABLE,
                        safeDetail = "The remote backup is no longer available",
                    ),
                )
            } else {
                throw e
            }
        }
    }

    override suspend fun checkRemoteAvailability(
        reference: RemoteReference,
    ): GatewayResult<RemoteAvailabilityStatus> = guarded {
        ensureConnected()
        val chatId = parseChatId(reference.remotePeerId)
        val messageId = parseMessageId(reference.remoteMessageId)
        try {
            session.request(TdApi.GetMessage(chatId, messageId))
            GatewayResult.Success(RemoteAvailabilityStatus.AVAILABLE)
        } catch (e: Throwable) {
            if (TdlibErrors.isNotFound(e)) {
                GatewayResult.Success(RemoteAvailabilityStatus.MISSING)
            } else {
                val mapped = TdlibErrors.toGatewayError(e)
                if (mapped.category == ErrorCategory.AUTH_REQUIRED ||
                    mapped.category == ErrorCategory.SESSION_EXPIRED ||
                    mapped.category == ErrorCategory.SESSION_REVOKED
                ) {
                    GatewayResult.Failure(mapped)
                } else if (mapped.category == ErrorCategory.DESTINATION_UNAVAILABLE) {
                    GatewayResult.Success(RemoteAvailabilityStatus.ACCESS_DENIED)
                } else {
                    throw e
                }
            }
        }
    }

    private suspend fun ensureConnected() {
        session.ensureStarted()
        if (session.status().state != AuthFlowState.CONNECTED) {
            throw TdlibCategoryException(ErrorCategory.AUTH_REQUIRED, "Telegram authorization is required")
        }
    }

    private suspend fun listDestinationsInternal(): List<BackupDestination> {
        val me = try {
            session.getMe()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Throwable) {
            TdlibDiagnostics.stage(logger, "destinations_account", "failed", e)
            throw e
        }
        TdlibDiagnostics.stage(logger, "destinations_account", "ok")
        val now = System.currentTimeMillis()
        val selfChat = discoverSavedMessagesChat(me)
        val saved = savedMessagesDestination(selfChat.id, me.id, now, isPremium = me.isPremium)
        val results = LinkedHashMap<String, BackupDestination>()
        results[saved.id.value] = saved

        val chatIds = try {
            session.listChatIds()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (TdlibErrors.isSessionAuthFailure(e)) {
                TdlibDiagnostics.stage(logger, "destinations_chat_lists", "failed", e)
                throw e
            }
            TdlibDiagnostics.stage(logger, "destinations_chat_lists", "skipped", e)
            // Saved Messages does not depend on chat-list or private-channel discovery.
            emptySet()
        }

        var skippedChannel = false
        var rateLimited = false
        for (chatId in chatIds) {
            if (chatId == selfChat.id) continue
            try {
                val destination = channelDestinationForChat(chatId, me, now)
                if (destination != null && destination.membershipConfirmed) {
                    results[destination.id.value] = destination
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Throwable) {
                if (TdlibErrors.isSessionAuthFailure(e)) {
                    TdlibDiagnostics.stage(logger, "destinations_private_channels", "failed", e)
                    throw e
                }
                if (!skippedChannel) {
                    TdlibDiagnostics.stage(logger, "destinations_channel_lookup", "skipped", e)
                }
                skippedChannel = true
                if (TdlibDiagnostics.category(e) == ErrorCategory.REMOTE_RATE_LIMIT) {
                    rateLimited = true
                    TdlibDiagnostics.stage(logger, "destinations_private_channels", "rate_limited", e)
                    break
                }
            }
        }
        if (!rateLimited) {
            TdlibDiagnostics.stage(
                logger,
                "destinations_private_channels",
                if (skippedChannel) "degraded" else "ok",
            )
        }
        TdlibDiagnostics.stage(logger, "destinations", "ok")
        return results.values.toList()
    }

    private suspend fun discoverSavedMessagesChat(me: TdApi.User): TdApi.Chat {
        var createFailure: Throwable? = null
        try {
            // For the current user, force=true creates/resolves the local self dialog without
            // relying on asynchronous GetDialogQuery init state; it cannot create a chat for
            // another user and the returned identity is verified below.
            val chat = session.request(TdApi.CreatePrivateChat(me.id, true)) as? TdApi.Chat
            if (chat != null && isSelfPrivateChat(chat, me.id)) {
                TdlibDiagnostics.stage(logger, "destinations_saved_messages", "ok_force")
                return chat
            }
            createFailure = TdlibCategoryException(
                ErrorCategory.TRANSIENT_SERVICE,
                "Telegram Saved Messages chat could not be verified",
            )
            TdlibDiagnostics.stage(logger, "destinations_saved_messages_create", "invalid_result")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Throwable) {
            if (TdlibErrors.isSessionAuthFailure(e)) throw e
            createFailure = e
            TdlibDiagnostics.stage(logger, "destinations_saved_messages_create", "failed", e)
        }

        var fallbackFailure: Throwable? = null
        try {
            val chat = session.getChat(me.id)
            if (isSelfPrivateChat(chat, me.id)) {
                TdlibDiagnostics.stage(logger, "destinations_saved_messages", "ok_get_chat")
                return chat
            }
            TdlibDiagnostics.stage(logger, "destinations_saved_messages_get_chat", "invalid_result")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Throwable) {
            TdlibDiagnostics.stage(logger, "destinations_saved_messages_get_chat", "failed", e)
            if (TdlibErrors.isSessionAuthFailure(e)) throw e
            fallbackFailure = e
        }

        val failure = listOfNotNull(createFailure, fallbackFailure)
            .firstOrNull { TdlibDiagnostics.category(it) == ErrorCategory.REMOTE_RATE_LIMIT }
            ?: TdlibCategoryException(
                ErrorCategory.TRANSIENT_SERVICE,
                "Telegram Saved Messages chat could not be resolved",
            )
        TdlibDiagnostics.stage(logger, "destinations_saved_messages", "failed", failure)
        throw failure
    }

    private fun isSelfPrivateChat(chat: TdApi.Chat?, accountId: Long): Boolean {
        val type = chat?.type as? TdApi.ChatTypePrivate ?: return false
        return chat.id > 0 && type.userId == accountId
    }

    private suspend fun channelDestinationForChat(
        chatId: Long,
        me: TdApi.User,
        now: Long,
    ): BackupDestination? {
        val chat = session.getChat(chatId)
        val type = chat.type as? TdApi.ChatTypeSupergroup ?: return null
        if (!type.isChannel) return null
        val supergroup = session.getSupergroup(type.supergroupId)
        if (!isPrivateChannel(supergroup)) return null
        val member = session.getChatMember(chat.id, me.id)
        return channelDestination(chat, supergroup, member, me.id, now, isPremium = me.isPremium)
    }

    private suspend fun resolveDestinationById(destinationId: DestinationId): BackupDestination {
        // Destination IDs are deterministic; list once when the caller only has the hashed ID.
        listDestinationsInternal().firstOrNull { it.id == destinationId }?.let { return it }
        throw TdlibCategoryException(
            ErrorCategory.DESTINATION_UNAVAILABLE,
            "The selected Telegram destination is not available",
        )
    }

    private suspend fun resolveDestination(
        destinationId: DestinationId,
        remotePeerId: String,
    ): BackupDestination {
        val chatId = parseChatId(remotePeerId)
        val me = session.getMe()
        val chat = try {
            session.getChat(chatId)
        } catch (e: Throwable) {
            if (TdlibErrors.isNotFound(e)) {
                throw TdlibCategoryException(
                    ErrorCategory.DESTINATION_UNAVAILABLE,
                    "The selected Telegram destination is not available",
                )
            }
            throw e
        }
        val now = System.currentTimeMillis()
        val destination = when (val type = chat.type) {
            is TdApi.ChatTypePrivate -> {
                if (type.userId != me.id || chat.id != chatId) null
                else savedMessagesDestination(chat.id, me.id, now, isPremium = me.isPremium)
            }
            is TdApi.ChatTypeSupergroup -> {
                if (!type.isChannel) {
                    null
                } else {
                    val supergroup = session.getSupergroup(type.supergroupId)
                    if (!isPrivateChannel(supergroup)) {
                        null
                    } else {
                        val member = session.getChatMember(chat.id, me.id)
                        channelDestination(chat, supergroup, member, me.id, now, isPremium = me.isPremium)
                    }
                }
            }
            else -> null
        } ?: throw TdlibCategoryException(
            ErrorCategory.DESTINATION_UNAVAILABLE,
            "The selected Telegram destination is not a supported Saved Messages/private channel",
        )
        if (destination.id != destinationId || destination.remotePeerId != remotePeerId) {
            throw TdlibCategoryException(
                ErrorCategory.DESTINATION_UNAVAILABLE,
                "The selected Telegram destination identity does not match",
            )
        }
        return destination
    }

    private fun savedMessagesDestination(
        chatId: Long,
        accountId: Long,
        nowMillis: Long,
        isPremium: Boolean,
    ): BackupDestination = BackupDestination(
        id = StableIds.destinationId(PROVIDER, accountId.toString(), chatId.toString()),
        provider = PROVIDER,
        accountRef = accountId.toString(),
        kind = DestinationKind.SAVED_MESSAGES,
        remotePeerId = chatId.toString(),
        displayName = "Saved Messages",
        capabilities = capabilities(canUpload = true, canDelete = true, isPremium = isPremium),
        membershipConfirmed = true,
        canPost = true,
        canReadHistory = true,
        availability = DestinationAvailability.AVAILABLE,
        lastVerifiedAtMillis = nowMillis,
    )

    private fun channelDestination(
        chat: TdApi.Chat,
        supergroup: TdApi.Supergroup,
        member: TdApi.ChatMember,
        accountId: Long,
        nowMillis: Long,
        isPremium: Boolean,
    ): BackupDestination {
        val status = member.status
        val creator = status is TdApi.ChatMemberStatusCreator && status.isMember
        val administrator = status as? TdApi.ChatMemberStatusAdministrator
        val ordinaryMember = status is TdApi.ChatMemberStatusMember
        val restrictedMember = status is TdApi.ChatMemberStatusRestricted && status.isMember
        val membershipConfirmed = creator || administrator != null || ordinaryMember || restrictedMember
        val canPost = creator || (administrator?.rights?.canPostMessages == true)
        val canDelete = creator || (administrator?.rights?.canDeleteMessages == true)
        val available = membershipConfirmed && supergroup.restrictionInfo == null
        return BackupDestination(
            id = StableIds.destinationId(PROVIDER, accountId.toString(), chat.id.toString()),
            provider = PROVIDER,
            accountRef = accountId.toString(),
            kind = DestinationKind.PRIVATE_CHANNEL,
            remotePeerId = chat.id.toString(),
            displayName = chat.title.ifBlank { "Private channel" },
            capabilities = capabilities(canUpload = canPost, canDelete = canDelete, isPremium = isPremium),
            membershipConfirmed = membershipConfirmed,
            canPost = canPost,
            canReadHistory = membershipConfirmed,
            availability = if (available) DestinationAvailability.AVAILABLE else DestinationAvailability.UNAVAILABLE,
            lastVerifiedAtMillis = nowMillis,
        )
    }

    private fun isPrivateChannel(supergroup: TdApi.Supergroup): Boolean {
        // In TDLib td_api.tl, Supergroup.usernames is @nullable and is null when a channel has
        // no usernames at all (i.e. a private channel). When non-null, verify no username is set.
        val usernames = supergroup.usernames ?: return true
        return usernames.activeUsernames.isNullOrEmpty() &&
            usernames.editableUsername.isNullOrBlank() &&
            usernames.collectibleUsernames.isNullOrEmpty() &&
            usernames.secondaryUsername.isNullOrBlank()
    }

    private fun isDestinationInaccessible(throwable: Throwable): Boolean =
        TdlibErrors.toGatewayError(throwable).category == ErrorCategory.DESTINATION_UNAVAILABLE

    private fun capabilities(
        canUpload: Boolean,
        canDelete: Boolean,
        isPremium: Boolean,
    ): DestinationCapabilities {
        val maxBytes = if (isPremium) MAX_PREMIUM_FILE_BYTES else MAX_STANDARD_FILE_BYTES
        return DestinationCapabilities(
            canUploadOriginal = canUpload,
            canDownloadOriginal = true,
            canEnumerateHistory = true,
            canDelete = canDelete,
            canVerifyRemoteSize = true,
            canVerifyRemoteSha256 = false,
            maxUploadBytes = maxBytes,
            maxDownloadBytes = maxBytes,
        )
    }

    private fun receiptFromMessage(
        message: TdApi.Message,
        destinationId: DestinationId,
        chatId: Long,
        clientToken: String,
    ): RemoteUploadReceipt? {
        if (message.chatId != chatId) return null
        val document = message.content as? TdApi.MessageDocument ?: return null
        val caption = document.caption?.text
        if (!TdlibCaption.containsExactToken(caption, clientToken)) return null
        val marker = TdlibCaption.markerFrom(caption) ?: return null
        val file = document.document.document
        val actualSize = file.size.takeIf { it > 0 }
        return RemoteUploadReceipt(
            reference = RemoteReference(
                destinationId = destinationId,
                remotePeerId = chatId.toString(),
                remoteMessageId = message.id.toString(),
                remoteFileReference = file.id.toString(),
                remoteFileSizeBytes = actualSize,
            ),
            remoteMetadata = RemoteFileMetadata(sizeBytes = actualSize),
            storedMarker = marker,
        )
    }

    private suspend fun searchByToken(
        chatId: Long,
        destinationId: DestinationId,
        clientToken: String,
    ): RemoteUploadReceipt? {
        var fromMessageId = 0L
        val visited = HashSet<Long>()
        var page = 0
        while (page < MAX_SEARCH_PAGES) {
            page++
            val found = try {
                session.request(
                    TdApi.SearchChatMessages(
                        chatId,
                        null,
                        clientToken,
                        null,
                        fromMessageId,
                        0,
                        SEARCH_PAGE_SIZE,
                        TdApi.SearchMessagesFilterDocument(),
                    ),
                ) as? TdApi.FoundChatMessages
                    ?: throw TdlibUnavailableException("Telegram search returned an unexpected response")
            } catch (e: Throwable) {
                val category = TdlibErrors.toGatewayError(e).category
                if (category == ErrorCategory.AUTH_REQUIRED ||
                    category == ErrorCategory.SESSION_EXPIRED ||
                    category == ErrorCategory.SESSION_REVOKED ||
                    category == ErrorCategory.REMOTE_RATE_LIMIT
                ) {
                    throw e
                }
                return null
            }
            for (message in found.messages) {
                val receipt = receiptFromMessage(message, destinationId, chatId, clientToken)
                if (receipt != null) return receipt
            }
            val next = found.nextFromMessageId
            if (next == 0L || !visited.add(next)) break
            fromMessageId = next
        }
        return null
    }

    /**
     * Bounded exact-token fallback when Telegram's server-side search misses the token caption (for
     * example due to search tokenization or topic-mode Saved Messages). It scans recent root history
     * and, for topic-mode Saved Messages, a bounded number of recent topics, all within one page
     * budget; every match still requires the exact caption token line.
     */
    private suspend fun findByTokenInHistory(
        chatId: Long,
        destinationId: DestinationId,
        clientToken: String,
    ): RemoteUploadReceipt? {
        var pagesScanned = 0
        var fromMessageId = 0L
        val visited = HashSet<Long>()
        while (pagesScanned < MAX_RECONCILE_HISTORY_PAGES) {
            val messages = historyMessages(chatId, fromMessageId) ?: break
            if (messages.isEmpty()) break
            pagesScanned++
            for (message in messages) {
                val receipt = receiptFromMessage(message, destinationId, chatId, clientToken)
                if (receipt != null) return receipt
            }
            val oldest = messages.lastOrNull()?.id ?: break
            if (oldest == fromMessageId || !visited.add(oldest)) break
            fromMessageId = oldest
        }
        val chat = try {
            session.getChat(chatId)
        } catch (e: Throwable) {
            if (TdlibErrors.isNotFound(e) || isDestinationInaccessible(e)) return null
            throw e
        }
        if (!chat.viewAsTopics) return null
        val topics = try {
            session.loadSavedMessagesTopics()
        } catch (e: Throwable) {
            if (TdlibErrors.isNotFound(e)) return null
            throw e
        }
        var topicsChecked = 0
        for (topic in topics) {
            if (pagesScanned >= MAX_RECONCILE_HISTORY_PAGES ||
                topicsChecked >= MAX_RECONCILE_TOPIC_ATTEMPTS
            ) {
                break
            }
            topicsChecked++
            var topicFrom = 0L
            val topicVisited = HashSet<Long>()
            while (pagesScanned < MAX_RECONCILE_HISTORY_PAGES) {
                val messages = topicMessages(topic.id, topicFrom) ?: break
                if (messages.isEmpty()) break
                pagesScanned++
                for (message in messages) {
                    val receipt = receiptFromMessage(message, destinationId, chatId, clientToken)
                    if (receipt != null) return receipt
                }
                val oldest = messages.lastOrNull()?.id ?: break
                if (oldest == topicFrom || !topicVisited.add(oldest)) break
                topicFrom = oldest
            }
        }
        return null
    }

    private suspend fun historyMessages(chatId: Long, fromMessageId: Long): List<TdApi.Message>? =
        try {
            val messages = session.request(
                TdApi.GetChatHistory(
                    chatId,
                    fromMessageId,
                    if (fromMessageId == 0L) 0 else -1,
                    HISTORY_PAGE_SIZE,
                    false,
                ),
            ) as? TdApi.Messages
            messages?.messages?.toList()
        } catch (e: Throwable) {
            if (TdlibErrors.isNotFound(e)) null else throw e
        }

    private suspend fun topicMessages(topicId: Long, fromMessageId: Long): List<TdApi.Message>? =
        try {
            val messages = session.request(
                TdApi.GetSavedMessagesTopicHistory(
                    topicId,
                    fromMessageId,
                    if (fromMessageId == 0L) 0 else -1,
                    HISTORY_PAGE_SIZE,
                ),
            ) as? TdApi.Messages
            messages?.messages?.toList()
        } catch (e: Throwable) {
            if (TdlibErrors.isNotFound(e)) null else throw e
        }

    private suspend fun historyPage(
        destinationId: DestinationId,
        chatId: Long,
        fromMessageId: Long,
    ): ParsedPage {
        val messages = session.request(
            TdApi.GetChatHistory(
                chatId,
                fromMessageId,
                if (fromMessageId == 0L) 0 else -1,
                HISTORY_PAGE_SIZE,
                false,
            ),
        ) as? TdApi.Messages
            ?: throw TdlibUnavailableException("Telegram chat history is unavailable")
        return ParsedPage(
            messages.messages.toList(),
            parseItems(destinationId, messages.messages, chatId),
        )
    }

    private suspend fun topicPage(
        destinationId: DestinationId,
        topicId: Long,
        fromMessageId: Long,
    ): ParsedPage {
        val messages = try {
            session.request(
                TdApi.GetSavedMessagesTopicHistory(
                    topicId,
                    fromMessageId,
                    if (fromMessageId == 0L) 0 else -1,
                    HISTORY_PAGE_SIZE,
                ),
            ) as? TdApi.Messages
        } catch (e: Throwable) {
            if (TdlibErrors.isNotFound(e)) null else throw e
        } ?: return ParsedPage(emptyList(), emptyList())
        return ParsedPage(
            messages.messages.toList(),
            parseItems(destinationId, messages.messages, null),
        )
    }

    private fun parseItems(
        destinationId: DestinationId,
        messages: Array<TdApi.Message>,
        chatId: Long?,
    ): List<ArchiveRemoteItem> {
        val items = ArrayList<ArchiveRemoteItem>(messages.size)
        for (message in messages) {
            // Conservative OD-P3-05 default (pending owner ratification): only marked document
            // messages with a positive Telegram file id are restorable archive entries. Text-only
            // marker messages and document messages without retrievable file identity are ignored
            // instead of being exposed as remotely available with a null file reference.
            val document = message.content as? TdApi.MessageDocument ?: continue
            val marker = TdlibCaption.markerFrom(document.caption?.text) ?: continue
            if (ArchiveMarkerCodec.decode(marker) == null) continue
            val file = document.document.document
            if (file.id <= 0) continue
            val size = file.size.takeIf { it > 0 }
            val reference = RemoteReference(
                destinationId = destinationId,
                remotePeerId = (chatId ?: message.chatId).toString(),
                remoteMessageId = message.id.toString(),
                remoteFileReference = file.id.toString(),
                remoteFileSizeBytes = size,
            )
            items += ArchiveRemoteItem(
                reference = reference,
                marker = marker,
                originalDisplayName = document.document.fileName,
                mimeType = document.document.mimeType,
                sizeBytes = size,
                uploadedAtMillis = message.date.toLong() * 1_000L,
                remoteAvailable = true,
                thumbnail = thumbnailInfoFor(document.document),
            )
        }
        return items
    }

    private sealed interface ResolvedDownload {
        data class Approved(val file: File) : ResolvedDownload
        data class Rejected(val error: GatewayError) : ResolvedDownload
    }

    /**
     * Validates TDLib's returned local path with the shared strict policy. A completed local
     * location outside FCG's app-private TDLib roots is never read.
     */
    private fun resolveDownloadedFile(downloaded: TdApi.File, stage: String): ResolvedDownload {
        val local = downloaded.local
        if (local?.isDownloadingCompleted != true) {
            TdlibDiagnostics.download(logger, stage, "path_rejected", "INCOMPLETE")
            return ResolvedDownload.Rejected(
                GatewayError(
                    category = ErrorCategory.INTEGRITY_MISMATCH,
                    safeDetail = "Telegram reported an incomplete download",
                ),
            )
        }
        val rawPath = local.path
        return when (val resolved = session.resolveApprovedDownload(rawPath)) {
            is TdlibResolvedPath.Approved -> ResolvedDownload.Approved(resolved.file)
            is TdlibResolvedPath.Rejected -> {
                TdlibDiagnostics.download(logger, stage, "path_rejected", resolved.reason.name)
                when (resolved.reason) {
                    TdlibPathRejection.BLANK,
                    TdlibPathRejection.MISSING,
                    -> ResolvedDownload.Rejected(
                        GatewayError(
                            category = ErrorCategory.TRANSIENT_SERVICE,
                            safeDetail = "Telegram did not provide a readable downloaded file",
                        ),
                    )
                    TdlibPathRejection.NOT_REGULAR_FILE -> ResolvedDownload.Rejected(
                        GatewayError(
                            category = ErrorCategory.INTEGRITY_MISMATCH,
                            safeDetail = "Telegram returned a downloaded path that is not a regular file",
                        ),
                    )
                    TdlibPathRejection.OUTSIDE_APP_STORAGE -> ResolvedDownload.Rejected(
                        GatewayError(
                            category = ErrorCategory.INTEGRITY_MISMATCH,
                            safeDetail = "Telegram returned a downloaded path outside FCG session storage",
                        ),
                    )
                    TdlibPathRejection.SYMLINK,
                    TdlibPathRejection.TRAVERSAL,
                    TdlibPathRejection.NOT_ABSOLUTE,
                    -> ResolvedDownload.Rejected(
                        GatewayError(
                            category = ErrorCategory.INTEGRITY_MISMATCH,
                            safeDetail = "Telegram returned an invalid downloaded path for FCG session storage",
                        ),
                    )
                }
            }
        }
    }

    private fun thumbnailInfoFor(document: TdApi.Document): RemoteThumbnailInfo? {
        val inline = document.minithumbnail
        val hasInlinePreview = inline != null &&
            inline.data.isNotEmpty() &&
            inline.width > 0 &&
            inline.height > 0
        val thumbnail = document.thumbnail
        val file = thumbnail?.file
        val downloadable = file != null && file.id > 0
        if (!downloadable && !hasInlinePreview) return null
        val width = thumbnail?.width?.takeIf { it > 0 } ?: inline?.width?.takeIf { it > 0 }
        val height = thumbnail?.height?.takeIf { it > 0 } ?: inline?.height?.takeIf { it > 0 }
        return RemoteThumbnailInfo(
            width = width,
            height = height,
            mimeType = thumbnail?.format?.let(::thumbnailFormatMime),
            sizeBytes = file?.size?.takeIf { it > 0 },
            downloadable = downloadable,
            hasInlinePreview = hasInlinePreview,
        )
    }

    private fun sniffImageMime(bytes: ByteArray): String? {
        fun startsWith(prefix: ByteArray): Boolean =
            bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it] }
        return when {
            startsWith(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())) -> "image/jpeg"
            bytes.size >= 12 &&
                startsWith("RIFF".toByteArray(Charsets.US_ASCII)) &&
                bytes.copyOfRange(8, 12).contentEquals("WEBP".toByteArray(Charsets.US_ASCII)) -> "image/webp"
            startsWith(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) -> "image/png"
            startsWith("GIF8".toByteArray(Charsets.US_ASCII)) -> "image/gif"
            else -> null
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString(separator = "") { byte ->
            String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff)
        }
    }

    private fun thumbnailFormatMime(format: TdApi.ThumbnailFormat): String? = when (format) {
        is TdApi.ThumbnailFormatJpeg -> "image/jpeg"
        is TdApi.ThumbnailFormatWebp -> "image/webp"
        is TdApi.ThumbnailFormatPng -> "image/png"
        is TdApi.ThumbnailFormatGif -> "image/gif"
        else -> null
    }

    private fun authFailure(detail: String): GatewayResult<AuthStatus> =
        GatewayResult.Failure(GatewayError(ErrorCategory.AUTH_REQUIRED, safeDetail = detail))

    private fun <T> integrityFailure(detail: String): GatewayResult<T> =
        GatewayResult.Failure(GatewayError(ErrorCategory.INTEGRITY_MISMATCH, safeDetail = detail))

    private fun parseChatId(value: String): Long =
        value.toLongOrNull()?.takeIf { it != 0L }
            ?: throw TdlibCategoryException(
                ErrorCategory.DESTINATION_UNAVAILABLE,
                "The Telegram destination identity is invalid",
            )

    private fun parseMessageId(value: String): Long =
        value.toLongOrNull()?.takeIf { it > 0 }
            ?: throw TdlibCategoryException(
                ErrorCategory.REMOTE_UNAVAILABLE,
                "The remote Telegram message identity is invalid",
            )

    private fun validatePhone(value: String): String {
        val phone = value.trim()
        val allowed = phone.length in 3..32 &&
            phone.all { it.isDigit() || it == '+' || it == ' ' || it == '-' || it == '(' || it == ')' }
        if (!allowed) throw TdlibCategoryException(ErrorCategory.AUTH_REQUIRED, "The phone number was rejected")
        return phone
    }

    private fun validateEmailAddress(value: String): String {
        val email = value.trim()
        val valid = email.length in 3..254 &&
            email.contains('@') &&
            !email.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f }
        if (!valid) throw TdlibCategoryException(ErrorCategory.AUTH_REQUIRED, "The email address was rejected")
        return email
    }

    private fun validateCode(value: String): String {
        val code = value.trim()
        if (code.isEmpty() || code.length > 64 || code.any { it.code < 0x20 || it.code == 0x7f }) {
            throw TdlibCategoryException(ErrorCategory.AUTH_REQUIRED, "The verification code was rejected")
        }
        return code
    }

    private fun validatePassword(value: String) {
        if (value.isEmpty() || value.length > 256 || value.any { it.code < 0x20 || it.code == 0x7f }) {
            throw TdlibCategoryException(ErrorCategory.AUTH_REQUIRED, "The password was rejected")
        }
    }

    private fun retryAfterSeconds(failed: TdApi.MessageSendingStateFailed): Long? =
        if (failed.retryAfter > 0) failed.retryAfter.toLong() else null

    private suspend fun <T> guarded(block: suspend () -> GatewayResult<T>): GatewayResult<T> =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            GatewayResult.Failure(TdlibErrors.toGatewayError(e))
        }

    private data class ParsedPage(
        val messages: List<TdApi.Message>,
        val items: List<ArchiveRemoteItem>,
    )

    private sealed interface ArchiveCursor {
        data class Root(val chatId: Long, val fromMessageId: Long) : ArchiveCursor
        data class TopicsStart(val chatId: Long) : ArchiveCursor
        data class Topic(
            val chatId: Long,
            val index: Int,
            val fromMessageId: Long,
        ) : ArchiveCursor

        fun encode(): String = when (this) {
            is Root -> "$CURSOR_VERSION|r|$chatId|$fromMessageId"
            is TopicsStart -> "$CURSOR_VERSION|s|$chatId"
            is Topic -> "$CURSOR_VERSION|t|$chatId|$index|$fromMessageId"
        }

        companion object {
            private const val CURSOR_VERSION = "v1"

            fun parse(raw: String?, chatId: Long): ArchiveCursor {
                if (raw == null) return Root(chatId, 0L)
                val parts = raw.split('|')
                if (parts.size < 3 || parts[0] != CURSOR_VERSION) {
                    throw TdlibCategoryException(
                        ErrorCategory.UNKNOWN_REDACTED,
                        "The archive page token is invalid",
                    )
                }
                if (parts[1] == "r" && parts.size == 4) {
                    val parsedChat = parts[2].toLongOrNull()
                    val from = parts[3].toLongOrNull()
                    if (parsedChat == chatId && from != null && from >= 0) return Root(chatId, from)
                }
                if (parts[1] == "s" && parts.size == 3) {
                    if (parts[2].toLongOrNull() == chatId) return TopicsStart(chatId)
                }
                if (parts[1] == "t" && parts.size == 5) {
                    val parsedChat = parts[2].toLongOrNull()
                    val index = parts[3].toIntOrNull()
                    val from = parts[4].toLongOrNull()
                    if (parsedChat == chatId && index != null && index >= 0 &&
                        from != null && from >= 0
                    ) {
                        return Topic(chatId, index, from)
                    }
                }
                throw TdlibCategoryException(
                    ErrorCategory.UNKNOWN_REDACTED,
                    "The archive page token is invalid",
                )
            }
        }
    }

    private companion object {
        const val PROVIDER = "telegram"
        const val HISTORY_PAGE_SIZE = 100
        const val SEARCH_PAGE_SIZE = 100
        const val MAX_SEARCH_PAGES = 20
        const val MAX_RECONCILE_HISTORY_PAGES = 20
        const val MAX_RECONCILE_TOPIC_ATTEMPTS = 20
        const val DOWNLOAD_BUFFER_SIZE = 64 * 1024
        const val MAX_THUMBNAIL_DOWNLOAD_BYTES = 512L * 1024L
        const val IMAGE_SNIFF_BYTES = 16
        const val STAGE_DOWNLOAD_ORIGINAL = "download_original"
        const val STAGE_DOWNLOAD_THUMBNAIL = "download_thumbnail"
        val MAX_STANDARD_FILE_BYTES: Long = 2_000L * 1024L * 1024L
        val MAX_PREMIUM_FILE_BYTES: Long = 4_000L * 1024L * 1024L
    }
}
