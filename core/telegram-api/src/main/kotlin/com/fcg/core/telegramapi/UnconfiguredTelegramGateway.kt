package com.fcg.core.telegramapi

import com.fcg.core.model.BackupDestination
import com.fcg.core.model.DestinationId
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.RemoteReference
import java.io.OutputStream

/**
 * Production-safe fail-closed gateway used when the build did not supply a configured live
 * integration. It makes no network calls, holds no credentials and reports the build-time reason
 * so the UI does not have to guess from a generic message.
 */
class UnconfiguredTelegramGateway(
    unavailableDetail: String = DEFAULT_UNAVAILABLE_DETAIL,
    private val unavailableReason: AuthUnavailableReason = AuthUnavailableReason.NOT_CONFIGURED,
) : TelegramGateway {
    private val detail = unavailableDetail.trim().also {
        require(it.isNotEmpty()) { "unavailableDetail must not be blank" }
    }

    init {
        require(
            unavailableReason == AuthUnavailableReason.NOT_CONFIGURED ||
                unavailableReason == AuthUnavailableReason.INVALID_CONFIGURATION,
        ) { "UnconfiguredTelegramGateway only supports configuration-related reasons" }
    }

    private val notConfigured = GatewayError(
        category = ErrorCategory.AUTH_REQUIRED,
        safeDetail = detail,
    )

    private val unavailableStatus = GatewayResult.Success(
        AuthStatus(
            state = AuthFlowState.UNAVAILABLE,
            accountRef = null,
            safeDetail = detail,
            unavailableReason = unavailableReason,
        ),
    )

    override suspend fun authStatus(): GatewayResult<AuthStatus> = unavailableStatus
    override suspend fun beginAuthorization(): GatewayResult<AuthStatus> = GatewayResult.Failure(notConfigured)
    override suspend fun submitPhoneNumber(phoneNumber: String): GatewayResult<AuthStatus> =
        GatewayResult.Failure(notConfigured)

    override suspend fun submitEmailAddress(emailAddress: String): GatewayResult<AuthStatus> =
        GatewayResult.Failure(notConfigured)

    override suspend fun submitEmailCode(code: String): GatewayResult<AuthStatus> =
        GatewayResult.Failure(notConfigured)

    override suspend fun submitVerificationCode(code: String): GatewayResult<AuthStatus> =
        GatewayResult.Failure(notConfigured)

    override suspend fun submitPassword(password: String): GatewayResult<AuthStatus> =
        GatewayResult.Failure(notConfigured)

    override suspend fun cancelAuthorization(): GatewayResult<AuthStatus> =
        GatewayResult.Success(AuthStatus(AuthFlowState.DISCONNECTED))

    override suspend fun logout(): GatewayResult<AuthStatus> =
        GatewayResult.Success(AuthStatus(AuthFlowState.DISCONNECTED))

    override suspend fun listDestinations(): GatewayResult<List<BackupDestination>> =
        GatewayResult.Failure(notConfigured)

    override suspend fun verifyDestination(destinationId: DestinationId): GatewayResult<BackupDestination> =
        GatewayResult.Failure(notConfigured)

    override suspend fun uploadOriginal(
        request: RemoteUploadRequest,
        onProgress: (bytesTransferred: Long) -> Unit,
    ): GatewayResult<RemoteUploadReceipt> = GatewayResult.Failure(notConfigured)

    override suspend fun findByClientToken(
        destinationId: DestinationId,
        remotePeerId: String,
        clientToken: String,
    ): GatewayResult<RemoteUploadReceipt?> = GatewayResult.Failure(notConfigured)

    override suspend fun downloadOriginal(
        reference: RemoteReference,
        sink: OutputStream,
        onProgress: (bytesTransferred: Long) -> Unit,
    ): GatewayResult<DownloadReceipt> = GatewayResult.Failure(notConfigured)

    override suspend fun downloadThumbnail(
        reference: RemoteReference,
        sink: OutputStream,
        onProgress: (bytesTransferred: Long) -> Unit,
    ): GatewayResult<ThumbnailReceipt> = GatewayResult.Failure(notConfigured)

    override suspend fun enumerateDestination(
        destinationId: DestinationId,
        pageToken: String?,
    ): GatewayResult<ArchivePage> = GatewayResult.Failure(notConfigured)

    override suspend fun deleteRemote(reference: RemoteReference): GatewayResult<Unit> =
        GatewayResult.Failure(notConfigured)

    override suspend fun checkRemoteAvailability(reference: RemoteReference): GatewayResult<RemoteAvailabilityStatus> =
        GatewayResult.Failure(notConfigured)

    companion object {
        const val DEFAULT_UNAVAILABLE_DETAIL =
            "Telegram integration is not configured in this build; no network request was made"
    }
}
