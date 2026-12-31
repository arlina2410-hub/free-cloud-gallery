package com.fcg.core.telegramapi

import com.fcg.core.model.BackupDestination
import com.fcg.core.model.DestinationId
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.RemoteReference
import java.io.OutputStream

/**
 * Production-safe default while OD-01/OD-02 (Telegram integration method and policy compliance)
 * remain unresolved. It makes no network calls, holds no credentials and fails closed.
 */
class UnconfiguredTelegramGateway : TelegramGateway {
    private val notConfigured = GatewayError(
        category = ErrorCategory.AUTH_REQUIRED,
        safeDetail = "No Telegram integration adapter is configured; Telegram feasibility is unresolved",
    )

    private val unavailableStatus = GatewayResult.Success(
        AuthStatus(
            state = AuthFlowState.UNAVAILABLE,
            accountRef = null,
            safeDetail = "No Telegram integration adapter is configured",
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

    override suspend fun enumerateDestination(
        destinationId: DestinationId,
        pageToken: String?,
    ): GatewayResult<ArchivePage> = GatewayResult.Failure(notConfigured)

    override suspend fun deleteRemote(reference: RemoteReference): GatewayResult<Unit> =
        GatewayResult.Failure(notConfigured)

    override suspend fun checkRemoteAvailability(reference: RemoteReference): GatewayResult<RemoteAvailabilityStatus> =
        GatewayResult.Failure(notConfigured)
}
