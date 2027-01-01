package com.fcg.core.telegramapi

import com.fcg.core.model.ArchiveMarker
import com.fcg.core.model.ArchiveMarkerCodec
import com.fcg.core.model.BackupDestination
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationCapabilities
import com.fcg.core.model.DestinationId
import com.fcg.core.model.DestinationKind
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteReference
import com.fcg.core.model.Sha256
import com.fcg.core.model.TimeProvider
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test

class TelegramGatewayContractTest {
    private val now = 1_700_000_000_000L
    private val clock = TimeProvider { now }
    private val destinationId = DestinationId("dst_test")

    private fun destination(
        peerId: String = "private-channel-1",
        maxUpload: Long = 20_000,
        maxDownload: Long = 20_000,
    ) = BackupDestination(
        id = destinationId,
        provider = "fake-test-double",
        accountRef = "fake-account-1",
        kind = DestinationKind.PRIVATE_CHANNEL,
        remotePeerId = peerId,
        displayName = "Synthetic test destination",
        capabilities = DestinationCapabilities(
            canUploadOriginal = true,
            canDownloadOriginal = true,
            canEnumerateHistory = true,
            canDelete = true,
            canVerifyRemoteSize = true,
            canVerifyRemoteSha256 = true,
            maxUploadBytes = maxUpload,
            maxDownloadBytes = maxDownload,
        ),
        membershipConfirmed = true,
        canPost = true,
        canReadHistory = true,
        availability = DestinationAvailability.AVAILABLE,
        lastVerifiedAtMillis = now,
        activeForNewWork = true,
    )

    private fun gateway(
        initiallyConnected: Boolean = true,
        expectedCode: String? = null,
        expectedPassword: String? = null,
        pageSize: Int = 50,
    ) = InMemoryTelegramGateway(
        destinations = listOf(destination()),
        timeProvider = clock,
        expectedCode = expectedCode,
        expectedPassword = expectedPassword,
        pageSize = pageSize,
        initiallyConnected = initiallyConnected,
    )

    private fun marker(backupId: String, bytes: ByteArray, name: String = "photo.jpg"): String =
        ArchiveMarkerCodec.encode(
            ArchiveMarker(
                backupId = RemoteBackupId(backupId),
                originalDisplayName = name,
                originalSizeBytes = bytes.size.toLong(),
                originalSha256 = Sha256.hex(bytes),
                originalMimeType = "image/jpeg",
            ),
        )

    private fun uploadRequest(
        bytes: ByteArray,
        clientToken: String = "client-token-1",
        name: String = "photo.jpg",
        mime: String? = "image/jpeg",
        requestDestinationId: DestinationId = destinationId,
        peerId: String = "private-channel-1",
    ) = RemoteUploadRequest(
        destinationId = requestDestinationId,
        destinationPeerId = peerId,
        clientToken = clientToken,
        marker = marker("rb_test", bytes, name),
        originalDisplayName = name,
        mimeType = mime,
        sizeBytes = bytes.size.toLong(),
        sha256 = Sha256.hex(bytes),
        content = ContentStreamProvider { ByteArrayInputStream(bytes) },
    )

    @Test
    fun unconfiguredGatewayFailsClosedWithoutPretending() = runTest {
        val unconfigured = UnconfiguredTelegramGateway()
        val status = unconfigured.authStatus().getOrNull()
        assertThat(status?.state).isEqualTo(AuthFlowState.UNAVAILABLE)
        assertThat(status?.unavailableReason).isEqualTo(AuthUnavailableReason.NOT_CONFIGURED)
        assertThat(status?.safeDetail).contains("not configured")
        assertThat(unconfigured.beginAuthorization().errorOrNull()?.category).isEqualTo(ErrorCategory.AUTH_REQUIRED)
        assertThat(unconfigured.listDestinations().errorOrNull()?.category).isEqualTo(ErrorCategory.AUTH_REQUIRED)
        assertThat(unconfigured.uploadOriginal(uploadRequest(byteArrayOf(1, 2, 3))).errorOrNull()?.category)
            .isEqualTo(ErrorCategory.AUTH_REQUIRED)
    }

    @Test
    fun unconfiguredGatewayReportsStructuredInvalidConfigurationReasonWithoutLeakingValues() = runTest {
        val detail = "This build contains invalid Telegram API credentials."
        val unconfigured = UnconfiguredTelegramGateway(
            unavailableDetail = detail,
            unavailableReason = AuthUnavailableReason.INVALID_CONFIGURATION,
        )
        val status = unconfigured.authStatus().getOrNull()
        assertThat(status?.state).isEqualTo(AuthFlowState.UNAVAILABLE)
        assertThat(status?.unavailableReason).isEqualTo(AuthUnavailableReason.INVALID_CONFIGURATION)
        assertThat(status?.safeDetail).isEqualTo(detail)
        assertThat(unconfigured.beginAuthorization().errorOrNull()?.safeDetail).isEqualTo(detail)
    }

    @Test
    fun structuredUnavailableReasonIsOnlyAcceptedForUnavailableStatus() {
        assertThrows(IllegalArgumentException::class.java) {
            AuthStatus(
                state = AuthFlowState.CONNECTED,
                unavailableReason = AuthUnavailableReason.NOT_CONFIGURED,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            UnconfiguredTelegramGateway(unavailableReason = AuthUnavailableReason.QR_CONFIRMATION_REQUIRED)
        }
    }

    @Test
    fun operationsFailClosedBeforeAuthorization() = runTest {
        val fake = InMemoryTelegramGateway(
            destinations = listOf(destination()),
            timeProvider = clock,
        )
        assertThat(fake.authStatus().getOrNull()?.state).isEqualTo(AuthFlowState.DISCONNECTED)
        assertThat(fake.listDestinations().errorOrNull()?.category).isEqualTo(ErrorCategory.AUTH_REQUIRED)
        assertThat(fake.uploadOriginal(uploadRequest(byteArrayOf(1, 2, 3))).errorOrNull()?.category)
            .isEqualTo(ErrorCategory.AUTH_REQUIRED)
        assertThat(fake.storedItemCount()).isEqualTo(0)
        assertThat(fake.uploadCallCount).isEqualTo(1)
    }

    @Test
    fun authorizationFlowAcceptsSyntheticInputsWithoutEchoingThem() = runTest {
        val syntheticPhone = "+10000000001"
        val syntheticCode = "13579"
        val syntheticPassword = "synthetic-password-for-test"
        val fake = gateway(
            initiallyConnected = false,
            expectedCode = syntheticCode,
            expectedPassword = syntheticPassword,
        )
        assertThat(fake.beginAuthorization().getOrNull()?.state).isEqualTo(AuthFlowState.WAITING_PHONE_NUMBER)
        val phoneResult = fake.submitPhoneNumber(syntheticPhone)
        assertThat(phoneResult.getOrNull()?.state).isEqualTo(AuthFlowState.WAITING_CODE)
        assertThat(phoneResult.toString()).doesNotContain(syntheticPhone)
        val wrongCode = fake.submitVerificationCode("00000")
        assertThat(wrongCode.errorOrNull()?.category).isEqualTo(ErrorCategory.AUTH_REQUIRED)
        assertThat(wrongCode.toString()).doesNotContain("00000")
        val codeResult = fake.submitVerificationCode(syntheticCode)
        assertThat(codeResult.getOrNull()?.state).isEqualTo(AuthFlowState.WAITING_PASSWORD)
        assertThat(codeResult.toString()).doesNotContain(syntheticCode)
        val wrongPassword = fake.submitPassword("wrong-synthetic-password")
        assertThat(wrongPassword.errorOrNull()?.category).isEqualTo(ErrorCategory.AUTH_REQUIRED)
        assertThat(wrongPassword.toString()).doesNotContain("wrong-synthetic-password")
        val connected = fake.submitPassword(syntheticPassword).getOrNull()
        assertThat(connected?.state).isEqualTo(AuthFlowState.CONNECTED)
        assertThat(connected?.accountRef).isEqualTo("fake-account-1")
        assertThat(connected.toString()).doesNotContain(syntheticPassword)
        assertThat(connected.toString()).doesNotContain(syntheticPhone)
        assertThat(connected.toString()).doesNotContain(syntheticCode)
        // Repeating an auth step after connection does not leak or bypass state.
        assertThat(fake.submitVerificationCode(syntheticCode).errorOrNull()?.category)
            .isEqualTo(ErrorCategory.AUTH_REQUIRED)
        assertThat(fake.logout().getOrNull()?.state).isEqualTo(AuthFlowState.DISCONNECTED)
        assertThat(fake.listDestinations().errorOrNull()?.category).isEqualTo(ErrorCategory.AUTH_REQUIRED)
    }

    @Test
    fun emailVerificationFlowRejectsBadInputsAndNeverEchoesThem() = runTest {
        val syntheticPhone = "+10000000002"
        val syntheticEmail = "synthetic@example.com"
        val syntheticEmailCode = "24680"
        val syntheticCode = "13579"
        val fake = InMemoryTelegramGateway(
            destinations = listOf(destination()),
            timeProvider = clock,
            requireEmailVerification = true,
            expectedEmailCode = syntheticEmailCode,
            expectedCode = syntheticCode,
            initiallyConnected = false,
        )
        assertThat(fake.beginAuthorization().getOrNull()?.state).isEqualTo(AuthFlowState.WAITING_PHONE_NUMBER)
        val phoneResult = fake.submitPhoneNumber(syntheticPhone)
        assertThat(phoneResult.getOrNull()?.state).isEqualTo(AuthFlowState.WAITING_EMAIL_ADDRESS)
        val badEmail = fake.submitEmailAddress("not-an-email")
        assertThat(badEmail.errorOrNull()?.category).isEqualTo(ErrorCategory.AUTH_REQUIRED)
        assertThat(badEmail.toString()).doesNotContain("not-an-email")
        val emailResult = fake.submitEmailAddress(syntheticEmail)
        assertThat(emailResult.getOrNull()?.state).isEqualTo(AuthFlowState.WAITING_EMAIL_CODE)
        assertThat(emailResult.toString()).doesNotContain(syntheticEmail)
        val badEmailCode = fake.submitEmailCode("00000")
        assertThat(badEmailCode.errorOrNull()?.category).isEqualTo(ErrorCategory.AUTH_REQUIRED)
        assertThat(badEmailCode.toString()).doesNotContain("00000")
        val emailCodeResult = fake.submitEmailCode(syntheticEmailCode)
        assertThat(emailCodeResult.getOrNull()?.state).isEqualTo(AuthFlowState.WAITING_CODE)
        assertThat(emailCodeResult.toString()).doesNotContain(syntheticEmailCode)
        assertThat(fake.submitVerificationCode(syntheticCode).getOrNull()?.state).isEqualTo(AuthFlowState.CONNECTED)
    }

    @Test
    fun uploadPreservesExactBytesAndReturnsRetrievableReferenceAndMarker() = runTest {
        val fake = gateway()
        val original = ByteArray(4096) { index -> (index % 251).toByte() }
        val request = uploadRequest(original)
        val progress = mutableListOf<Long>()
        val receipt = fake.uploadOriginal(request) { progress += it }.getOrNull()
        assertThat(receipt).isNotNull()
        val reference = receipt!!.reference
        assertThat(reference.destinationId).isEqualTo(destinationId)
        assertThat(reference.remotePeerId).isEqualTo("private-channel-1")
        assertThat(reference.remoteMessageId).isNotEmpty()
        assertThat(receipt.remoteMetadata?.sizeBytes).isEqualTo(original.size.toLong())
        assertThat(receipt.remoteMetadata?.sha256).isEqualTo(Sha256.hex(original))
        assertThat(receipt.storedMarker).isEqualTo(request.marker)
        assertThat(fake.storedBytesFor(reference)!!.toList()).isEqualTo(original.toList())
        assertThat(progress.last()).isEqualTo(original.size.toLong())
        assertThat(fake.storedUploadCount).isEqualTo(1)
    }

    @Test
    fun duplicateClientTokenReusesExistingRemoteItem() = runTest {
        val fake = gateway()
        val original = "original-bytes".toByteArray()
        val first = fake.uploadOriginal(uploadRequest(original, clientToken = "same-token")).getOrNull()!!
        val second = fake.uploadOriginal(uploadRequest(original, clientToken = "same-token")).getOrNull()!!
        assertThat(second.reference).isEqualTo(first.reference)
        assertThat(fake.storedUploadCount).isEqualTo(1)
        val found = fake.findByClientToken(destinationId, "private-channel-1", "same-token").getOrNull()
        assertThat(found?.reference).isEqualTo(first.reference)
        assertThat(fake.findByClientToken(destinationId, "private-channel-1", "unknown-token").getOrNull()).isNull()
        val different = fake.uploadOriginal(uploadRequest(original, clientToken = "other-token")).getOrNull()!!
        assertThat(different.reference.remoteMessageId).isNotEqualTo(first.reference.remoteMessageId)
        assertThat(fake.storedUploadCount).isEqualTo(2)
    }

    @Test
    fun lostUploadResponseCanBeReconciledWithoutDuplicatingRemoteCopy() = runTest {
        val fake = gateway()
        val original = "lost-response-bytes".toByteArray()
        fake.loseNextUploadResponse = true
        val firstAttempt = fake.uploadOriginal(uploadRequest(original, clientToken = "reconcile-token"))
        assertThat(firstAttempt.errorOrNull()?.category).isEqualTo(ErrorCategory.TRANSIENT_SERVICE)
        assertThat(fake.storedUploadCount).isEqualTo(1)
        val found = fake.findByClientToken(destinationId, "private-channel-1", "reconcile-token").getOrNull()
        assertThat(found).isNotNull()
        val retry = fake.uploadOriginal(uploadRequest(original, clientToken = "reconcile-token")).getOrNull()
        assertThat(retry?.reference).isEqualTo(found?.reference)
        assertThat(fake.storedUploadCount).isEqualTo(1)
    }

    @Test
    fun uploadRejectsOversizedUnknownDestinationAndChangedStream() = runTest {
        val fake = gateway()
        val oversized = ByteArray(30) { 1 }
        val small = InMemoryTelegramGateway(
            destinations = listOf(destination(maxUpload = 10)),
            timeProvider = clock,
            initiallyConnected = true,
        )
        assertThat(small.uploadOriginal(uploadRequest(oversized)).errorOrNull()?.category)
            .isEqualTo(ErrorCategory.FILE_TOO_LARGE)
        assertThat(fake.uploadOriginal(uploadRequest(byteArrayOf(1), peerId = "wrong-peer")).errorOrNull()?.category)
            .isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
        assertThat(
            fake.uploadOriginal(uploadRequest(byteArrayOf(1, 2, 3), requestDestinationId = DestinationId("missing")))
                .errorOrNull()?.category,
        ).isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
        val declaredWrong = uploadRequest(byteArrayOf(1, 2, 3)).copy(
            content = ContentStreamProvider { ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)) },
        )
        assertThat(fake.uploadOriginal(declaredWrong).errorOrNull()?.category)
            .isEqualTo(ErrorCategory.FILE_TOO_LARGE)
        val wrongSha = uploadRequest(byteArrayOf(1, 2, 3)).copy(sha256 = "a".repeat(64))
        assertThat(fake.uploadOriginal(wrongSha).errorOrNull()?.category)
            .isEqualTo(ErrorCategory.LOCAL_SOURCE_CHANGED)
        assertThat(fake.storedUploadCount).isEqualTo(0)
    }

    @Test
    fun downloadReturnsExactBytesAndDetectsSimulatedCorruption() = runTest {
        val fake = gateway()
        val original = ByteArray(8192) { index -> ((index * 7) % 256).toByte() }
        val receipt = fake.uploadOriginal(uploadRequest(original)).getOrNull()!!
        val sink = ByteArrayOutputStream()
        val download = fake.downloadOriginal(receipt.reference, sink).getOrNull()
        assertThat(download?.bytesWritten).isEqualTo(original.size.toLong())
        assertThat(download?.sha256).isEqualTo(Sha256.hex(original))
        assertThat(sink.toByteArray().toList()).isEqualTo(original.toList())

        fake.corruptNextDownloadBytes = true
        val corruptSink = ByteArrayOutputStream()
        val corrupt = fake.downloadOriginal(receipt.reference, corruptSink).getOrNull()!!
        assertThat(corruptSink.toByteArray().toList()).isNotEqualTo(original.toList())
        assertThat(corrupt.sha256).isNotEqualTo(Sha256.hex(original))

        fake.failNextDownload(GatewayError(ErrorCategory.NETWORK_UNAVAILABLE))
        assertThat(fake.downloadOriginal(receipt.reference, ByteArrayOutputStream()).errorOrNull()?.category)
            .isEqualTo(ErrorCategory.NETWORK_UNAVAILABLE)
        val missing = receipt.reference.copy(remoteMessageId = "missing")
        assertThat(fake.downloadOriginal(missing, ByteArrayOutputStream()).errorOrNull()?.category)
            .isEqualTo(ErrorCategory.REMOTE_UNAVAILABLE)
    }

    @Test
    fun fileTooLargeCanBeReportedWithRetryWait() = runTest {
        val fake = gateway()
        fake.failNextUpload(GatewayError(ErrorCategory.REMOTE_RATE_LIMIT, retryAfterSeconds = 90))
        val failure = fake.uploadOriginal(uploadRequest(byteArrayOf(1, 2))).errorOrNull()
        assertThat(failure?.category).isEqualTo(ErrorCategory.REMOTE_RATE_LIMIT)
        assertThat(failure?.retryAfterSeconds).isEqualTo(90)
        assertThat(fake.storedUploadCount).isEqualTo(0)
    }

    @Test
    fun enumerationPaginatesAndDeleteMakesItemUnavailable() = runTest {
        val fake = gateway(pageSize = 2)
        val references = (1..3).map { index ->
            val bytes = "item-$index".toByteArray()
            fake.uploadOriginal(uploadRequest(bytes, clientToken = "token-$index", name = "item-$index.jpg"))
                .getOrNull()!!.reference
        }
        val firstPage = fake.enumerateDestination(destinationId).getOrNull()!!
        assertThat(firstPage.items).hasSize(2)
        assertThat(firstPage.nextPageToken).isNotNull()
        val secondPage = fake.enumerateDestination(destinationId, firstPage.nextPageToken).getOrNull()!!
        assertThat(secondPage.items).hasSize(1)
        assertThat(secondPage.nextPageToken).isNull()
        val all = (firstPage.items + secondPage.items)
        assertThat(all).hasSize(3)
        assertThat(all.mapNotNull { it.marker }).hasSize(3)

        assertThat(fake.checkRemoteAvailability(references[0]).getOrNull()).isEqualTo(RemoteAvailabilityStatus.AVAILABLE)
        fake.setAvailability(references[1], RemoteAvailabilityStatus.ACCESS_DENIED)
        assertThat(fake.checkRemoteAvailability(references[1]).getOrNull())
            .isEqualTo(RemoteAvailabilityStatus.ACCESS_DENIED)
        assertThat(fake.deleteRemote(references[0]).errorOrNull()).isNull()
        assertThat(fake.checkRemoteAvailability(references[0]).getOrNull()).isEqualTo(RemoteAvailabilityStatus.MISSING)
        assertThat(fake.enumerateDestination(destinationId).getOrNull()!!.items).hasSize(2)
        assertThat(fake.deleteRemote(references[0]).errorOrNull()?.category).isEqualTo(ErrorCategory.REMOTE_UNAVAILABLE)
        assertThat(fake.deleteCallCount).isEqualTo(2)
    }

    @Test
    fun verifyDestinationRefreshesNonSecretMetadata() = runTest {
        val fake = gateway()
        val refreshed = fake.verifyDestination(destinationId).getOrNull()
        assertThat(refreshed?.availability).isEqualTo(DestinationAvailability.AVAILABLE)
        assertThat(refreshed?.lastVerifiedAtMillis).isEqualTo(now)
        assertThat(fake.verifyDestination(DestinationId("missing")).errorOrNull()?.category)
            .isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
    }

    @Test
    fun zeroLengthReadsDuringUploadAndDownloadPreserveExactBytes() = runTest {
        val fake = gateway()
        val original = ByteArray(1024) { index -> ((index * 13) % 256).toByte() }
        var zeroReadServed = false
        val request = uploadRequest(original).copy(
            content = ContentStreamProvider {
                object : ByteArrayInputStream(original) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (!zeroReadServed) {
                            zeroReadServed = true
                            return 0
                        }
                        return super.read(b, off, len)
                    }
                }
            },
        )
        val receipt = fake.uploadOriginal(request).getOrNull()
        assertThat(receipt).isNotNull()
        assertThat(fake.storedBytesFor(receipt!!.reference)!!.toList()).isEqualTo(original.toList())

        fake.injectZeroLengthReadOnNextDownload = true
        val sink = ByteArrayOutputStream()
        val download = fake.downloadOriginal(receipt.reference, sink).getOrNull()
        assertThat(download).isNotNull()
        assertThat(download!!.bytesWritten).isEqualTo(original.size.toLong())
        assertThat(sink.toByteArray().toList()).isEqualTo(original.toList())
    }

    @Test
    fun archiveRemoteItemRequiresFileReferenceWhenAvailable() {
        val reference = RemoteReference(
            destinationId = destinationId,
            remotePeerId = "private-channel-1",
            remoteMessageId = "message-1",
            remoteFileReference = null,
        )
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveRemoteItem(reference = reference, remoteAvailable = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveRemoteItem(reference = reference.copy(remoteFileReference = "  "), remoteAvailable = true)
        }
        val unavailable = ArchiveRemoteItem(reference = reference, remoteAvailable = false)
        assertThat(unavailable.remoteAvailable).isFalse()
        val available = ArchiveRemoteItem(
            reference = reference.copy(remoteFileReference = "file-1"),
            remoteAvailable = true,
        )
        assertThat(available.remoteAvailable).isTrue()
        assertThat(available.reference.remoteFileReference).isEqualTo("file-1")
    }
}
