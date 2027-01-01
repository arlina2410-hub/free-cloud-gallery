package com.fcg.core.telegramtdlib

import com.fcg.core.model.ArchiveMarker
import com.fcg.core.model.ArchiveMarkerCodec
import com.fcg.core.model.DestinationId
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.Sha256
import com.fcg.core.security.AesGcmSecretStore
import com.fcg.core.security.InMemoryEncryptedBlobBackend
import com.fcg.core.security.KeyProvider
import com.fcg.core.security.SafeLogger
import org.drinkless.tdlib.TdApi
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.spec.SecretKeySpec

/**
 * JVM test double for the TDLib transport. It never touches `org.drinkless.tdlib.Client` and
 * therefore never loads the native `tdjni` library.
 */
internal class FakeTdlibClient(
    private val onUpdate: (TdApi.Object) -> Unit,
) : TdlibClient {
    val requests = CopyOnWriteArrayList<TdApi.Function<*>>()
    var closed = false
        private set
    var destroyed = false
        private set

    @Volatile
    var responder: suspend (TdApi.Function<*>) -> TdApi.Object = { TdApi.Ok() }

    override suspend fun request(function: TdApi.Function<*>): TdApi.Object {
        requests += function
        return responder(function)
    }

    override suspend fun close() {
        closed = true
        onUpdate(TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateClosed()))
    }

    override fun destroy() {
        destroyed = true
    }

    fun emit(update: TdApi.Object) {
        onUpdate(update)
    }

    inline fun <reified T : TdApi.Function<*>> sent(): List<T> = requests.filterIsInstance<T>()
}

internal class FakeTdlibClientFactory : TdlibClientFactory {
    lateinit var client: FakeTdlibClient
        private set

    var responder: suspend (TdApi.Function<*>) -> TdApi.Object = { TdApi.Ok() }
        set(value) {
            field = value
            if (this::client.isInitialized) {
                client.responder = value
            }
        }

    override fun create(onUpdate: (TdApi.Object) -> Unit): TdlibClient =
        FakeTdlibClient(onUpdate).also {
            it.responder = responder
            client = it
        }
}

internal object TestSecrets {
    val keyProvider = KeyProvider { SecretKeySpec(ByteArray(32) { 7 }, "AES") }

    fun store(): AesGcmSecretStore =
        AesGcmSecretStore(keyProvider, InMemoryEncryptedBlobBackend())
}

internal class TdlibTestHarness(
    val tempRoot: File = Files.createTempDirectory("fcg-tdlib-test").toFile(),
    logger: SafeLogger? = null,
) {
    val credentials = TdlibCredentials.from("123456", "0123456789abcdef0123456789abcdef")!!
    val storage = TdlibStorageConfig(
        databaseDirectory = File(tempRoot, "database"),
        filesDirectory = File(tempRoot, "files"),
        stagingDirectory = File(tempRoot, "staging"),
        deviceModel = "FCG test",
        systemVersion = "test",
        applicationVersion = "test",
    )
    val secretStore = TestSecrets.store()
    val factory = FakeTdlibClientFactory()
    val gateway = TdlibTelegramGateway(
        credentials = credentials,
        storage = storage,
        secretStore = secretStore,
        clientFactory = factory,
        logger = logger,
        downloadTimeoutMillis = 600L,
        downloadPollIntervalMillis = 10L,
    )

    val client: FakeTdlibClient
        get() = factory.client

    fun cleanup() {
        gateway.close()
        tempRoot.deleteRecursively()
    }
}

internal object TdlibTestData {
    const val ACCOUNT_ID = 42L
    const val SELF_CHAT_ID = 777L
    const val CHANNEL_ID = -100123L
    const val CHANNEL_SUPERGROUP_ID = 123L
    const val PUBLIC_CHANNEL_ID = -100999L
    const val PUBLIC_SUPERGROUP_ID = 999L

    fun user(id: Long = ACCOUNT_ID): TdApi.User = TdApi.User().apply {
        this.id = id
        firstName = "FCG"
    }

    fun privateChat(id: Long = SELF_CHAT_ID, userId: Long = ACCOUNT_ID): TdApi.Chat =
        TdApi.Chat().apply {
            this.id = id
            type = TdApi.ChatTypePrivate(userId)
            title = "Saved Messages"
        }

    fun channelChat(
        id: Long = CHANNEL_ID,
        supergroupId: Long = CHANNEL_SUPERGROUP_ID,
        title: String = "Private Backups",
    ): TdApi.Chat = TdApi.Chat().apply {
        this.id = id
        type = TdApi.ChatTypeSupergroup(supergroupId, true)
        this.title = title
    }

    fun privateSupergroup(
        id: Long = CHANNEL_SUPERGROUP_ID,
        usernames: TdApi.Usernames = noUsernames(),
    ): TdApi.Supergroup = TdApi.Supergroup().apply {
        this.id = id
        this.usernames = usernames
        isChannel = true
        restrictionInfo = null
    }

    fun publicSupergroup(id: Long = PUBLIC_SUPERGROUP_ID): TdApi.Supergroup =
        privateSupergroup(id, TdApi.Usernames(arrayOf("publicchannel"), emptyArray(), "", emptyArray(), ""))

    fun noUsernames(): TdApi.Usernames =
        TdApi.Usernames(emptyArray(), emptyArray(), "", emptyArray(), "")

    fun creatorMember(): TdApi.ChatMember = TdApi.ChatMember(
        TdApi.MessageSenderUser(ACCOUNT_ID),
        "",
        0,
        0,
        TdApi.ChatMemberStatusCreator(true, true),
    )

    fun documentMessage(
        id: Long,
        chatId: Long,
        caption: String?,
        fileName: String = "photo.jpg",
        mimeType: String? = "image/jpeg",
        fileId: Int = 55,
        sizeBytes: Long = 5,
        dateSeconds: Int = 1_700_000_000,
        localPath: String? = null,
        thumbnail: TdApi.Thumbnail? = null,
        minithumbnail: TdApi.Minithumbnail? = null,
        captionEntities: Array<TdApi.TextEntity> = emptyArray(),
        localCompleted: Boolean = true,
    ): TdApi.Message = TdApi.Message().apply {
        this.id = id
        this.chatId = chatId
        this.date = dateSeconds
        sendingState = TdApi.MessageSendingStatePending(0)
        content = TdApi.MessageDocument(
            TdApi.Document(
                fileName,
                mimeType,
                minithumbnail,
                thumbnail,
                TdApi.File(
                    fileId,
                    sizeBytes,
                    sizeBytes,
                    localPath?.let {
                        TdApi.LocalFile(
                            it,
                            true,
                            true,
                            !localCompleted,
                            localCompleted,
                            0,
                            if (localCompleted) sizeBytes else 0L,
                            if (localCompleted) sizeBytes else 0L,
                        )
                    },
                    null,
                ),
            ),
            TdApi.FormattedText(caption ?: "", captionEntities),
        )
    }

    fun thumbnail(
        fileId: Int = 901,
        width: Int = 90,
        height: Int = 60,
        sizeBytes: Long = 3,
        localPath: String? = null,
        format: TdApi.ThumbnailFormat = TdApi.ThumbnailFormatJpeg(),
        localCompleted: Boolean = true,
    ): TdApi.Thumbnail = TdApi.Thumbnail(
        format,
        width,
        height,
        TdApi.File(
            fileId,
            sizeBytes,
            sizeBytes,
            localPath?.let {
                TdApi.LocalFile(
                    it,
                    true,
                    true,
                    !localCompleted,
                    localCompleted,
                    0,
                    if (localCompleted) sizeBytes else 0L,
                    if (localCompleted) sizeBytes else 0L,
                )
            },
            null,
        ),
    )

    fun marker(
        name: String = "photo.jpg",
        size: Long = 5,
        sha256: String = Sha256.hex("hello".toByteArray()),
        mime: String? = "image/jpeg",
    ): String = ArchiveMarkerCodec.encode(
        ArchiveMarker(
            backupId = RemoteBackupId("rb_test"),
            originalDisplayName = name,
            originalSizeBytes = size,
            originalSha256 = sha256,
            originalMimeType = mime,
        ),
    )

    fun destinationId(chatId: Long, accountId: Long = ACCOUNT_ID): DestinationId =
        com.fcg.core.model.StableIds.destinationId("telegram", accountId.toString(), chatId.toString())
}

/**
 * Deterministic TDLib backend for a connected account with Saved Messages, one private channel and
 * one public channel. Tests replace individual responses as needed.
 */
internal class TdlibReadyBackend {
    var loadChatCalls = 0
    var history: Array<TdApi.Message> = emptyArray()
    var searchMessages: Array<TdApi.Message> = emptyArray()
    var messages: MutableMap<Long, TdApi.Message> = mutableMapOf()
    var files: MutableMap<Int, TdApi.File> = mutableMapOf()
    var downloadFileHandler: (suspend (TdApi.DownloadFile) -> TdApi.Object)? = null
    var deletedRevoke: Boolean? = null
    var deletedMessageIds: List<Long> = emptyList()
    var historyCalls = 0

    suspend fun handle(function: TdApi.Function<*>): TdApi.Object = when (function) {
        is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateReady()
        is TdApi.GetMe -> TdlibTestData.user()
        is TdApi.CreatePrivateChat -> TdlibTestData.privateChat()
        is TdApi.LoadChats -> {
            loadChatCalls++
            if (loadChatCalls <= 2) TdApi.Ok() else throw TdlibRequestException(404, "Not Found")
        }
        is TdApi.GetChats -> TdApi.Chats(
            3,
            longArrayOf(
                TdlibTestData.SELF_CHAT_ID,
                TdlibTestData.CHANNEL_ID,
                TdlibTestData.PUBLIC_CHANNEL_ID,
            ),
        )
        is TdApi.GetChat -> when (function.chatId) {
            TdlibTestData.SELF_CHAT_ID -> TdlibTestData.privateChat()
            TdlibTestData.CHANNEL_ID -> TdlibTestData.channelChat()
            TdlibTestData.PUBLIC_CHANNEL_ID -> TdlibTestData.channelChat(
                TdlibTestData.PUBLIC_CHANNEL_ID,
                TdlibTestData.PUBLIC_SUPERGROUP_ID,
                "Public channel",
            )
            else -> throw TdlibRequestException(404, "Chat not found")
        }
        is TdApi.GetSupergroup -> when (function.supergroupId) {
            TdlibTestData.CHANNEL_SUPERGROUP_ID -> TdlibTestData.privateSupergroup()
            TdlibTestData.PUBLIC_SUPERGROUP_ID -> TdlibTestData.publicSupergroup()
            else -> throw TdlibRequestException(404, "Supergroup not found")
        }
        is TdApi.GetChatMember -> TdlibTestData.creatorMember()
        is TdApi.GetChatHistory -> {
            historyCalls++
            TdApi.Messages(history.size, history)
        }
        is TdApi.SearchChatMessages -> TdApi.FoundChatMessages(searchMessages.size, searchMessages, 0)
        is TdApi.GetMessage -> messages[function.messageId]
            ?: throw TdlibRequestException(404, "Message not found")
        is TdApi.GetFile -> files[function.fileId]
            ?: throw TdlibRequestException(404, "File not found")
        is TdApi.DownloadFile -> downloadFileHandler?.invoke(function)
            ?: files[function.fileId]
            ?: throw TdlibRequestException(404, "File not found")
        is TdApi.DeleteMessages -> {
            deletedRevoke = function.revoke
            deletedMessageIds = function.messageIds.toList()
            TdApi.Ok()
        }
        is TdApi.SendMessage -> throw AssertionError("SendMessage must be handled by the test")
        else -> TdApi.Ok()
    }
}
