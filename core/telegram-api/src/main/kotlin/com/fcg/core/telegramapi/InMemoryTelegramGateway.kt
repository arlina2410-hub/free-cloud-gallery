package com.fcg.core.telegramapi

import com.fcg.core.model.BackupDestination
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationId
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.RemoteFileMetadata
import com.fcg.core.model.RemoteReference
import com.fcg.core.model.RemoteThumbnailInfo
import com.fcg.core.model.Sha256
import com.fcg.core.model.TimeProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Deterministic in-memory test double for the provider-neutral [TelegramGateway] contract.
 *
 * It exists so FCG's queue, persistence, reconstruction and restore logic can be tested without a
 * live Telegram account, network access or Telegram credentials. It is NOT an adapter and must
 * never be used as a production Telegram implementation. All test authentication inputs are
 * synthetic values supplied by tests; they are validated transiently and never stored or echoed.
 */
class InMemoryTelegramGateway(
    destinations: List<BackupDestination> = emptyList(),
    private val timeProvider: TimeProvider = TimeProvider { System.currentTimeMillis() },
    private val expectedCode: String? = null,
    private val expectedPassword: String? = null,
    private val requireEmailVerification: Boolean = false,
    private val expectedEmailCode: String? = null,
    private val pageSize: Int = 50,
    initiallyConnected: Boolean = false,
) : TelegramGateway {
    private val destinations = destinations.associateBy { it.id }.toMutableMap()
    private val stored = LinkedHashMap<String, StoredRemoteItem>()
    private val temporaryClientTokens = HashMap<String, String>()
    private val scriptedUploadOutcomes = ArrayDeque<GatewayError?>()
    private val scriptedDownloadOutcomes = ArrayDeque<GatewayError?>()
    private val scriptedThumbnailOutcomes = ArrayDeque<GatewayError?>()
    private val availabilityOverrides = HashMap<String, RemoteAvailabilityStatus>()
    private var authState: AuthFlowState =
        if (initiallyConnected) AuthFlowState.CONNECTED else AuthFlowState.DISCONNECTED
    private var messageCounter = 0L
    private var verifiedPhoneToken: String? = null

    var loseNextUploadResponse: Boolean = false
    var failNextLogout: GatewayError? = null
    var logoutCouldNotBeConfirmed: Boolean = false
    var logoutCallCount: Int = 0
        private set
    var tamperNextUploadReceiptSha: Boolean = false
    var corruptNextDownloadBytes: Boolean = false
    var injectZeroLengthReadOnNextDownload: Boolean = false
    var reportSizeMetadata: Boolean = true
    var reportSha256Metadata: Boolean = true
    var failEnumerateOnCallNumber: Int? = null
    private var enumerateCallCount: Int = 0
    var uploadCallCount: Int = 0
        private set
    var storedUploadCount: Int = 0
        private set
    var downloadCallCount: Int = 0
        private set
    var thumbnailDownloadCallCount: Int = 0
        private set
    var deleteCallCount: Int = 0
        private set

    init {
        require(pageSize >= 1) { "pageSize must be at least 1" }
        require(!initiallyConnected || expectedPassword == null || expectedCode == null) {
            "Cannot start connected when an interactive password/code challenge is configured"
        }
    }

    fun registerDestination(destination: BackupDestination) {
        destinations[destination.id] = destination
    }

    fun failNextUpload(error: GatewayError) {
        scriptedUploadOutcomes.addLast(error)
    }

    fun failNextDownload(error: GatewayError) {
        scriptedDownloadOutcomes.addLast(error)
    }

    fun failNextThumbnail(error: GatewayError) {
        scriptedThumbnailOutcomes.addLast(error)
    }

    fun setAvailability(reference: RemoteReference, status: RemoteAvailabilityStatus) {
        availabilityOverrides[key(reference.destinationId, reference.remotePeerId, reference.remoteMessageId)] = status
    }

    fun storedItemCount(): Int = stored.size

    fun storedBytesFor(reference: RemoteReference): ByteArray? =
        stored[key(reference.destinationId, reference.remotePeerId, reference.remoteMessageId)]?.bytes?.copyOf()

    fun storedThumbnailBytesFor(reference: RemoteReference): ByteArray? =
        stored[key(reference.destinationId, reference.remotePeerId, reference.remoteMessageId)]?.thumbnail?.bytes?.copyOf()

    fun removeThumbnail(reference: RemoteReference) {
        val itemKey = key(reference.destinationId, reference.remotePeerId, reference.remoteMessageId)
        val item = stored[itemKey] ?: return
        stored[itemKey] = item.copy(thumbnail = null)
    }

    private fun key(destinationId: DestinationId, peerId: String, messageId: String): String =
        "${destinationId.value}\u0000$peerId\u0000$messageId"

    private fun clientTokenKey(destinationId: DestinationId, peerId: String, clientToken: String): String =
        "${destinationId.value}\u0000$peerId\u0000$clientToken"

    private fun disconnected(): GatewayResult.Failure = GatewayResult.Failure(
        GatewayError(ErrorCategory.AUTH_REQUIRED, safeDetail = "Telegram integration is not authorized"),
    )

    private fun requireConnected(): GatewayResult.Failure? =
        if (authState == AuthFlowState.CONNECTED) null else disconnected()

    private fun accountRef(): String = "fake-account-1"

    override suspend fun authStatus(): GatewayResult<AuthStatus> =
        GatewayResult.Success(
            AuthStatus(
                state = authState,
                accountRef = if (authState == AuthFlowState.CONNECTED) accountRef() else null,
            ),
        )

    override suspend fun beginAuthorization(): GatewayResult<AuthStatus> {
        authState = AuthFlowState.WAITING_PHONE_NUMBER
        verifiedPhoneToken = null
        return GatewayResult.Success(AuthStatus(authState))
    }

    override suspend fun submitPhoneNumber(phoneNumber: String): GatewayResult<AuthStatus> {
        if (authState != AuthFlowState.WAITING_PHONE_NUMBER) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.AUTH_REQUIRED, safeDetail = "Authorization is not waiting for a phone number"),
            )
        }
        if (phoneNumber.isBlank()) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.AUTH_REQUIRED, safeDetail = "Phone number input was rejected"),
            )
        }
        // Only a transient boolean marker is kept; the supplied value is never stored or echoed.
        verifiedPhoneToken = "phone-entered"
        authState = if (requireEmailVerification) {
            AuthFlowState.WAITING_EMAIL_ADDRESS
        } else {
            AuthFlowState.WAITING_CODE
        }
        return GatewayResult.Success(
            AuthStatus(
                authState,
                safeDetail = if (requireEmailVerification) "Email address required" else "Verification code required",
            ),
        )
    }

    override suspend fun submitEmailAddress(emailAddress: String): GatewayResult<AuthStatus> {
        if (authState != AuthFlowState.WAITING_EMAIL_ADDRESS) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.AUTH_REQUIRED, safeDetail = "Authorization is not waiting for an email address"),
            )
        }
        if (emailAddress.isBlank() || !emailAddress.contains("@")) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.AUTH_REQUIRED, safeDetail = "Email address input was rejected"),
            )
        }
        authState = AuthFlowState.WAITING_EMAIL_CODE
        return GatewayResult.Success(AuthStatus(authState, safeDetail = "Email verification code required"))
    }

    override suspend fun submitEmailCode(code: String): GatewayResult<AuthStatus> {
        if (authState != AuthFlowState.WAITING_EMAIL_CODE) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.AUTH_REQUIRED, safeDetail = "Authorization is not waiting for an email code"),
            )
        }
        if (code.isBlank() || (expectedEmailCode != null && code != expectedEmailCode)) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.AUTH_REQUIRED, safeDetail = "Email verification input was rejected"),
            )
        }
        authState = AuthFlowState.WAITING_CODE
        return GatewayResult.Success(AuthStatus(authState, safeDetail = "Verification code required"))
    }

    override suspend fun submitVerificationCode(code: String): GatewayResult<AuthStatus> {
        if (authState != AuthFlowState.WAITING_CODE) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.AUTH_REQUIRED, safeDetail = "Authorization is not waiting for a code"),
            )
        }
        if (code.isBlank() || (expectedCode != null && code != expectedCode)) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.AUTH_REQUIRED, safeDetail = "Verification input was rejected"),
            )
        }
        authState = if (expectedPassword != null) {
            AuthFlowState.WAITING_PASSWORD
        } else {
            AuthFlowState.CONNECTED
        }
        return GatewayResult.Success(AuthStatus(authState, accountRef = if (authState == AuthFlowState.CONNECTED) accountRef() else null))
    }

    override suspend fun submitPassword(password: String): GatewayResult<AuthStatus> {
        if (authState != AuthFlowState.WAITING_PASSWORD) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.AUTH_REQUIRED, safeDetail = "Authorization is not waiting for a password"),
            )
        }
        if (password.isBlank() || (expectedPassword != null && password != expectedPassword)) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.AUTH_REQUIRED, safeDetail = "Authentication input was rejected"),
            )
        }
        authState = AuthFlowState.CONNECTED
        return GatewayResult.Success(AuthStatus(authState, accountRef = accountRef()))
    }

    override suspend fun cancelAuthorization(): GatewayResult<AuthStatus> {
        if (authState != AuthFlowState.CONNECTED) {
            authState = AuthFlowState.CANCELLED
        }
        return GatewayResult.Success(AuthStatus(authState, accountRef = if (authState == AuthFlowState.CONNECTED) accountRef() else null))
    }

    override suspend fun logout(): GatewayResult<AuthStatus> {
        logoutCallCount++
        // Local session teardown always happens, even when remote logout is reported as failed.
        authState = AuthFlowState.DISCONNECTED
        verifiedPhoneToken = null
        failNextLogout?.let { error ->
            failNextLogout = null
            return GatewayResult.Failure(error)
        }
        val unconfirmed = logoutCouldNotBeConfirmed
        logoutCouldNotBeConfirmed = false
        return GatewayResult.Success(
            AuthStatus(
                state = authState,
                safeDetail = if (unconfirmed) {
                    "Local Telegram session cleared; remote logout could not be confirmed"
                } else {
                    null
                },
            ),
        )
    }

    override suspend fun listDestinations(): GatewayResult<List<BackupDestination>> {
        requireConnected()?.let { return it }
        return GatewayResult.Success(destinations.values.toList())
    }

    override suspend fun verifyDestination(destinationId: DestinationId): GatewayResult<BackupDestination> {
        requireConnected()?.let { return it }
        val destination = destinations[destinationId]
            ?: return GatewayResult.Failure(
                GatewayError(ErrorCategory.DESTINATION_UNAVAILABLE, safeDetail = "Destination not found"),
            )
        val refreshed = destination.copy(
            availability = DestinationAvailability.AVAILABLE,
            lastVerifiedAtMillis = timeProvider.nowMillis(),
        )
        destinations[destinationId] = refreshed
        return GatewayResult.Success(refreshed)
    }

    override suspend fun uploadOriginal(
        request: RemoteUploadRequest,
        onProgress: (bytesTransferred: Long) -> Unit,
    ): GatewayResult<RemoteUploadReceipt> {
        uploadCallCount++
        requireConnected()?.let { return it }
        val destination = destinations[request.destinationId]
            ?: return GatewayResult.Failure(
                GatewayError(ErrorCategory.DESTINATION_UNAVAILABLE, safeDetail = "Destination not found"),
            )
        if (destination.remotePeerId != request.destinationPeerId) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.DESTINATION_UNAVAILABLE, safeDetail = "Destination peer mismatch"),
            )
        }
        if (!destination.membershipConfirmed || !destination.canPost || !destination.capabilities.canUploadOriginal) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.DESTINATION_UNAVAILABLE, safeDetail = "Destination cannot accept uploads"),
            )
        }
        val existingId = temporaryClientTokens[clientTokenKey(request.destinationId, request.destinationPeerId, request.clientToken)]
        if (existingId != null) {
            val existing = stored[existingId]
            if (existing != null) return GatewayResult.Success(existing.toReceipt(reportSizeMetadata, reportSha256Metadata))
        }
        val maxUpload = destination.capabilities.maxUploadBytes
        if (maxUpload == null) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.CAPABILITY_UNKNOWN, safeDetail = "Upload limit is not configured"),
            )
        }
        if (request.sizeBytes > maxUpload) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.FILE_TOO_LARGE, safeDetail = "Original exceeds the destination limit"),
            )
        }
        scriptedUploadOutcomes.removeFirstOrNull()?.let { return GatewayResult.Failure(it) }

        val bytes = try {
            request.content.openStream().use { input ->

                val buffer = ByteArray(16 * 1024)
                val output = ByteArrayOutputStream()
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    output.write(buffer, 0, read)
                    total += read
                    if (total > request.sizeBytes || total > maxUpload) {
                        return GatewayResult.Failure(
                            GatewayError(ErrorCategory.FILE_TOO_LARGE, safeDetail = "Upload stream exceeded declared size"),
                        )
                    }
                    onProgress(total)
                }
                output.toByteArray()
            }
        } catch (_: Exception) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.TRANSIENT_SERVICE, safeDetail = "Test gateway could not read transfer stream"),
            )
        }
        if (bytes.size.toLong() != request.sizeBytes) {
            return GatewayResult.Failure(
                GatewayError(
                    ErrorCategory.LOCAL_SOURCE_CHANGED,
                    safeDetail = "Stream size did not match declared original size",
                ),
            )
        }
        val sha = Sha256.hex(bytes)
        if (!sha.equals(request.sha256, ignoreCase = true)) {
            return GatewayResult.Failure(
                GatewayError(
                    ErrorCategory.LOCAL_SOURCE_CHANGED,
                    safeDetail = "Stream hash did not match declared original hash",
                ),
            )
        }
        messageCounter++
        val messageId = "fake-message-$messageCounter"
        val item = StoredRemoteItem(
            destinationId = request.destinationId,
            remotePeerId = request.destinationPeerId,
            remoteMessageId = messageId,
            remoteFileReference = "fake-file-$messageCounter",
            originalDisplayName = request.originalDisplayName,
            mimeType = request.mimeType,
            sizeBytes = request.sizeBytes,
            sha256 = sha,
            bytes = bytes,
            marker = request.marker,
            clientToken = request.clientToken,
            uploadedAtMillis = timeProvider.nowMillis(),
            thumbnail = request.thumbnail?.let { preview ->
                StoredThumbnail(
                    bytes = preview.bytes.copyOf(),
                    mimeType = preview.mimeType,
                    width = preview.width,
                    height = preview.height,
                )
            },
        )
        stored[key(item.destinationId, item.remotePeerId, item.remoteMessageId)] = item
        temporaryClientTokens[clientTokenKey(item.destinationId, item.remotePeerId, item.clientToken)] = key(
            item.destinationId,
            item.remotePeerId,
            item.remoteMessageId,
        )
        storedUploadCount++
        if (loseNextUploadResponse) {
            loseNextUploadResponse = false
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.TRANSIENT_SERVICE, safeDetail = "Simulated lost upload response"),
            )
        }
        if (tamperNextUploadReceiptSha) {
            tamperNextUploadReceiptSha = false
            val mismatched = item.toReceipt(reportSizeMetadata, reportSha256Metadata).copy(
                remoteMetadata = RemoteFileMetadata(
                    sizeBytes = if (reportSizeMetadata) item.sizeBytes else null,
                    sha256 = "0".repeat(64),
                ),
            )
            return GatewayResult.Success(mismatched)
        }
        return GatewayResult.Success(item.toReceipt(reportSizeMetadata, reportSha256Metadata))
    }

    override suspend fun findByClientToken(
        destinationId: DestinationId,
        remotePeerId: String,
        clientToken: String,
    ): GatewayResult<RemoteUploadReceipt?> {
        requireConnected()?.let { return it }
        val storedKey = temporaryClientTokens[clientTokenKey(destinationId, remotePeerId, clientToken)]
            ?: return GatewayResult.Success(null)
        val item = stored[storedKey] ?: return GatewayResult.Success(null)
        return GatewayResult.Success(item.toReceipt(reportSizeMetadata, reportSha256Metadata))
    }

    override suspend fun downloadOriginal(
        reference: RemoteReference,
        sink: OutputStream,
        onProgress: (bytesTransferred: Long) -> Unit,
    ): GatewayResult<DownloadReceipt> {
        downloadCallCount++
        requireConnected()?.let { return it }
        val storedItem = stored[key(reference.destinationId, reference.remotePeerId, reference.remoteMessageId)]
            ?: return GatewayResult.Failure(
                GatewayError(ErrorCategory.REMOTE_UNAVAILABLE, safeDetail = "Remote item not found"),
            )
        scriptedDownloadOutcomes.removeFirstOrNull()?.let { return GatewayResult.Failure(it) }
        val source = if (corruptNextDownloadBytes) {
            corruptNextDownloadBytes = false
            storedItem.bytes.copyOf().also { copy ->
                if (copy.isNotEmpty()) copy[0] = (copy[0].toInt() xor 0x01).toByte()
            }
        } else {
            storedItem.bytes
        }
        val input = if (injectZeroLengthReadOnNextDownload) {
            injectZeroLengthReadOnNextDownload = false
            object : ByteArrayInputStream(source) {
                private var zeroReadPending = true

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (zeroReadPending) {
                        zeroReadPending = false
                        return 0
                    }
                    return super.read(b, off, len)
                }
            }
        } else {
            source.inputStream()
        }
        input.use { stream ->
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                sink.write(buffer, 0, read)
                total += read
                onProgress(total)
            }
            sink.flush()
            return GatewayResult.Success(
                DownloadReceipt(bytesWritten = total, sha256 = Sha256.hex(source)),
            )
        }
    }

    override suspend fun downloadThumbnail(
        reference: RemoteReference,
        sink: OutputStream,
        onProgress: (bytesTransferred: Long) -> Unit,
    ): GatewayResult<ThumbnailReceipt> {
        thumbnailDownloadCallCount++
        requireConnected()?.let { return it }
        val storedItem = stored[key(reference.destinationId, reference.remotePeerId, reference.remoteMessageId)]
            ?: return GatewayResult.Failure(
                GatewayError(ErrorCategory.REMOTE_UNAVAILABLE, safeDetail = "Remote item not found"),
            )
        scriptedThumbnailOutcomes.removeFirstOrNull()?.let { return GatewayResult.Failure(it) }
        val thumbnail = storedItem.thumbnail
            ?: return GatewayResult.Failure(
                GatewayError(
                    ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                    safeDetail = "This remote item has no preview thumbnail",
                ),
            )
        sink.write(thumbnail.bytes)
        sink.flush()
        onProgress(thumbnail.bytes.size.toLong())
        return GatewayResult.Success(
            ThumbnailReceipt(
                bytesWritten = thumbnail.bytes.size.toLong(),
                mimeType = thumbnail.mimeType,
                width = thumbnail.width,
                height = thumbnail.height,
                sha256 = Sha256.hex(thumbnail.bytes),
            ),
        )
    }

    override suspend fun enumerateDestination(
        destinationId: DestinationId,
        pageToken: String?,
    ): GatewayResult<ArchivePage> {
        requireConnected()?.let { return it }
        enumerateCallCount++
        if (failEnumerateOnCallNumber == enumerateCallCount) {
            failEnumerateOnCallNumber = null
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.TRANSIENT_SERVICE, safeDetail = "Simulated enumeration failure"),
            )
        }
        if (destinationId !in destinations) {
            return GatewayResult.Failure(
                GatewayError(ErrorCategory.DESTINATION_UNAVAILABLE, safeDetail = "Destination not found"),
            )
        }
        val all = stored.values.filter { it.destinationId == destinationId }
        val offset = when (pageToken) {
            null -> 0
            else -> pageToken.toIntOrNull()?.takeIf { it >= 0 } ?: return GatewayResult.Success(
                ArchivePage(items = emptyList(), nextPageToken = null),
            )
        }
        val page = all.drop(offset).take(pageSize)
        val next = if (offset + page.size < all.size) (offset + page.size).toString() else null
        val items = page.map { item ->
            ArchiveRemoteItem(
                reference = item.reference(),
                marker = item.marker,
                originalDisplayName = item.originalDisplayName,
                mimeType = item.mimeType,
                sizeBytes = item.sizeBytes,
                uploadedAtMillis = item.uploadedAtMillis,
                remoteAvailable = true,
                thumbnail = item.thumbnail?.let { preview ->
                    RemoteThumbnailInfo(
                        width = preview.width,
                        height = preview.height,
                        mimeType = preview.mimeType,
                        sizeBytes = preview.bytes.size.toLong(),
                        downloadable = true,
                        hasInlinePreview = false,
                    )
                },
            )
        }
        return GatewayResult.Success(ArchivePage(items = items, nextPageToken = next))
    }

    override suspend fun deleteRemote(reference: RemoteReference): GatewayResult<Unit> {
        deleteCallCount++
        requireConnected()?.let { return it }
        val itemKey = key(reference.destinationId, reference.remotePeerId, reference.remoteMessageId)
        val removed = stored.remove(itemKey)
            ?: return GatewayResult.Failure(
                GatewayError(ErrorCategory.REMOTE_UNAVAILABLE, safeDetail = "Remote item not found"),
            )
        temporaryClientTokens.remove(clientTokenKey(removed.destinationId, removed.remotePeerId, removed.clientToken))
        availabilityOverrides.remove(itemKey)
        return GatewayResult.Success(Unit)
    }

    override suspend fun checkRemoteAvailability(reference: RemoteReference): GatewayResult<RemoteAvailabilityStatus> {
        requireConnected()?.let { return it }
        val itemKey = key(reference.destinationId, reference.remotePeerId, reference.remoteMessageId)
        val override = availabilityOverrides[itemKey]
        if (override != null) return GatewayResult.Success(override)
        return GatewayResult.Success(
            if (itemKey in stored) RemoteAvailabilityStatus.AVAILABLE else RemoteAvailabilityStatus.MISSING,
        )
    }

    private data class StoredRemoteItem(
        val destinationId: DestinationId,
        val remotePeerId: String,
        val remoteMessageId: String,
        val remoteFileReference: String,
        val originalDisplayName: String,
        val mimeType: String?,
        val sizeBytes: Long,
        val sha256: String,
        val bytes: ByteArray,
        val marker: String,
        val clientToken: String,
        val uploadedAtMillis: Long,
        val thumbnail: StoredThumbnail? = null,
    ) {
        fun reference(): RemoteReference = RemoteReference(
            destinationId = destinationId,
            remotePeerId = remotePeerId,
            remoteMessageId = remoteMessageId,
            remoteFileReference = remoteFileReference,
            remoteFileSizeBytes = sizeBytes,
        )

        fun toReceipt(reportSize: Boolean, reportSha: Boolean): RemoteUploadReceipt = RemoteUploadReceipt(
            reference = reference(),
            remoteMetadata = RemoteFileMetadata(
                sizeBytes = if (reportSize) sizeBytes else null,
                sha256 = if (reportSha) sha256 else null,
            ),
            storedMarker = marker,
        )
    }

    private data class StoredThumbnail(
        val bytes: ByteArray,
        val mimeType: String,
        val width: Int,
        val height: Int,
    )
}
