package com.fcg.core.telegramapi

import com.fcg.core.model.BackupDestination
import com.fcg.core.model.DestinationId
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.RemoteFileMetadata
import com.fcg.core.model.RemoteReference
import java.io.InputStream
import java.io.OutputStream

/**
 * Provider-neutral authentication flow states. No phone number, code, password, API hash, session
 * key or token is ever exposed by this model.
 */
enum class AuthFlowState {
    DISCONNECTED,
    WAITING_PHONE_NUMBER,
    WAITING_EMAIL_ADDRESS,
    WAITING_EMAIL_CODE,
    WAITING_CODE,
    WAITING_PASSWORD,
    CONNECTED,
    SESSION_EXPIRED,
    SESSION_REVOKED,
    CANCELLED,
    UNAVAILABLE,
}

/**
 * Structured reason for [AuthFlowState.UNAVAILABLE]. It lets the UI distinguish a build without
 * Telegram application credentials from a configured client that is initializing or waiting on an
 * unsupported/limited Telegram authorization step, without parsing human-readable detail text.
 */
enum class AuthUnavailableReason {
    NOT_CONFIGURED,
    INVALID_CONFIGURATION,
    NOT_INITIALIZED,
    INITIALIZING,
    ACCOUNT_NOT_REGISTERED,
    QR_CONFIRMATION_REQUIRED,
    PREMIUM_PURCHASE_REQUIRED,
    UNSUPPORTED_STATE,
}

/** Non-secret auth status returned to FCG. */
data class AuthStatus(
    val state: AuthFlowState,
    val accountRef: String? = null,
    val safeDetail: String? = null,
    val unavailableReason: AuthUnavailableReason? = null,
) {
    init {
        require(unavailableReason == null || state == AuthFlowState.UNAVAILABLE) {
            "unavailableReason is only valid when state is UNAVAILABLE"
        }
    }
}

/** Redacted error returned across the gateway boundary. */
data class GatewayError(
    val category: ErrorCategory,
    val retryAfterSeconds: Long? = null,
    val safeDetail: String? = null,
) {
    init {
        require(retryAfterSeconds == null || retryAfterSeconds >= 0) {
            "retryAfterSeconds must not be negative"
        }
    }
}

sealed interface GatewayResult<out T> {
    data class Success<T>(val value: T) : GatewayResult<T>
    data class Failure(val error: GatewayError) : GatewayResult<Nothing>

    fun getOrNull(): T? = (this as? Success)?.value
    fun errorOrNull(): GatewayError? = (this as? Failure)?.error
}

fun interface ContentStreamProvider {
    suspend fun openStream(): InputStream
}

/**
 * A request to send exactly the original bytes. The gateway must read the stream with bounded
 * buffers, preserve the provided filename bytes/type (subject to verified API capability) and
 * never compress, transcode or split the payload.
 */
data class RemoteUploadRequest(
    val destinationId: DestinationId,
    val destinationPeerId: String,
    val clientToken: String,
    val marker: String,
    val originalDisplayName: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val sha256: String,
    val content: ContentStreamProvider,
) {
    init {
        require(destinationPeerId.isNotBlank()) { "destinationPeerId must not be blank" }
        require(clientToken.isNotBlank()) { "clientToken must not be blank" }
        require(marker.isNotBlank()) { "marker must not be blank" }
        require(originalDisplayName.isNotBlank()) { "originalDisplayName must not be blank" }
        require(sizeBytes >= 0) { "sizeBytes must not be negative" }
        require(sha256.length == 64) { "sha256 must be 64 hex chars" }
    }
}

data class RemoteUploadReceipt(
    val reference: RemoteReference,
    val remoteMetadata: RemoteFileMetadata? = null,
    val storedMarker: String? = null,
)

data class DownloadReceipt(
    val bytesWritten: Long,
    val sha256: String? = null,
)

data class ArchiveRemoteItem(
    val reference: RemoteReference,
    val marker: String? = null,
    val originalDisplayName: String? = null,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    val uploadedAtMillis: Long? = null,
    val remoteAvailable: Boolean = true,
) {
    init {
        require(!remoteAvailable || !reference.remoteFileReference.isNullOrBlank()) {
            "remoteAvailable requires a non-blank remoteFileReference"
        }
    }
}

data class ArchivePage(
    val items: List<ArchiveRemoteItem>,
    val nextPageToken: String? = null,
)

enum class RemoteAvailabilityStatus {
    AVAILABLE,
    MISSING,
    ACCESS_DENIED,
    UNKNOWN,
}

/**
 * The single Telegram integration boundary. Only provider-neutral capabilities validated by the
 * PRD are exposed; no Bot API or TDLib-specific concepts leak into domain/data modules.
 *
 * Authentication methods accept sensitive values (phone/code/password) transiently; implementations
 * must never log, persist in plaintext, return, or place them in error text/fixtures.
 */
interface TelegramGateway {
    suspend fun authStatus(): GatewayResult<AuthStatus>

    suspend fun beginAuthorization(): GatewayResult<AuthStatus>

    suspend fun submitPhoneNumber(phoneNumber: String): GatewayResult<AuthStatus>

    suspend fun submitEmailAddress(emailAddress: String): GatewayResult<AuthStatus>

    suspend fun submitEmailCode(code: String): GatewayResult<AuthStatus>

    suspend fun submitVerificationCode(code: String): GatewayResult<AuthStatus>

    suspend fun submitPassword(password: String): GatewayResult<AuthStatus>

    suspend fun cancelAuthorization(): GatewayResult<AuthStatus>

    /** Disconnects FCG without deleting remote content by default (FR-034). */
    suspend fun logout(): GatewayResult<AuthStatus>

    suspend fun listDestinations(): GatewayResult<List<BackupDestination>>

    suspend fun verifyDestination(destinationId: DestinationId): GatewayResult<BackupDestination>

    suspend fun uploadOriginal(
        request: RemoteUploadRequest,
        onProgress: (bytesTransferred: Long) -> Unit = {},
    ): GatewayResult<RemoteUploadReceipt>

    /**
     * Reconciles ambiguous uploads by finding a previously stored FCG-managed item carrying the
     * same client token. Prevents duplicate remote copies after lost responses/process death.
     */
    suspend fun findByClientToken(
        destinationId: DestinationId,
        remotePeerId: String,
        clientToken: String,
    ): GatewayResult<RemoteUploadReceipt?>

    suspend fun downloadOriginal(
        reference: RemoteReference,
        sink: OutputStream,
        onProgress: (bytesTransferred: Long) -> Unit = {},
    ): GatewayResult<DownloadReceipt>

    suspend fun enumerateDestination(
        destinationId: DestinationId,
        pageToken: String? = null,
    ): GatewayResult<ArchivePage>

    suspend fun deleteRemote(reference: RemoteReference): GatewayResult<Unit>

    suspend fun checkRemoteAvailability(reference: RemoteReference): GatewayResult<RemoteAvailabilityStatus>
}
