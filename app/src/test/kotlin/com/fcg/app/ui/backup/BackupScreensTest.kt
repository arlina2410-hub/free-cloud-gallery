package com.fcg.app.ui.backup

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fcg.app.platform.BackupAuthUiState
import com.fcg.app.testItem
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.data.CacheEntryState
import com.fcg.core.data.CacheUsage
import com.fcg.core.database.ArchiveScanRecord
import com.fcg.core.database.ArchiveScanState
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationId
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.IntegrityEvidence
import com.fcg.core.model.IntegrityLevel
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.model.PreflightOutcome
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.RemoteReference
import com.fcg.core.model.WorkItem
import com.fcg.core.model.WorkItemId
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkProvenance
import com.fcg.core.model.WorkState
import com.fcg.core.security.GateState
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.AuthUnavailableReason
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class BackupScreensTest {
    @get:Rule
    val rule = createComposeRule()

    private fun unlockedGate() = BackupAuthUiState(gateState = GateState.UNLOCKED)

    private fun record(
        id: String,
        name: String = "$id.jpg",
        mime: String? = "image/jpeg",
        status: RemoteBackupStatus = RemoteBackupStatus.CONFIRMED,
    ): RemoteBackupRecord = RemoteBackupRecord(
        id = RemoteBackupId(id),
        destinationId = DestinationId("dst_test"),
        remoteReference = RemoteReference(
            destinationId = DestinationId("dst_test"),
            remotePeerId = "peer-1",
            remoteMessageId = "msg-$id",
            remoteFileReference = "file-$id",
            remoteFileSizeBytes = 1_000L,
        ),
        originalDisplayName = name,
        originalMimeType = mime,
        originalSizeBytes = 1_000L,
        originalCaptureDateMillis = 1_699_999_000_000L,
        uploadedAtMillis = 1_700_000_000_000L,
        originalSha256 = "a".repeat(64),
        integrity = IntegrityEvidence(IntegrityLevel.SHA256_VERIFIED, "hash matched", 1_700_000_000_000L),
        status = status,
        confirmedAtMillis = if (status == RemoteBackupStatus.CONFIRMED) 1_700_000_000_000L else null,
    )

    private fun workUi(
        id: String = "w-1",
        operation: WorkOperation = WorkOperation.UPLOAD,
        state: WorkState = WorkState.FAILED,
        title: String = "Holiday.jpg",
        canRetry: Boolean = true,
        canCancel: Boolean = true,
    ): WorkItemUi {
        val item = WorkItem(
            id = WorkItemId(id),
            operation = operation,
            provenance = WorkProvenance.MANUAL,
            localMediaId = if (operation == WorkOperation.UPLOAD) com.fcg.core.model.LocalMediaId("local-1") else null,
            remoteBackupId = if (operation != WorkOperation.UPLOAD) RemoteBackupId("rb-1") else null,
            newRemoteBackupId = if (operation == WorkOperation.UPLOAD) RemoteBackupId("rb-new-$id") else null,
            destinationId = DestinationId("dst_test"),
            state = state,
            attemptCount = 1,
            lastErrorCategory = if (state == WorkState.FAILED) ErrorCategory.NETWORK_UNAVAILABLE else null,
            redactedErrorDetail = if (state == WorkState.FAILED) "Offline" else null,
            restoreTargetLocationRef = if (operation == WorkOperation.RESTORE) "mediastore:images:Pictures/FCG" else null,
            idempotencyKey = "key-$id",
            createdAtMillis = 1_700_000_000_000L,
            updatedAtMillis = 1_700_000_000_000L,
        )
        return WorkUiMapping.toUi(item, localName = title, remoteName = title).copy(
            canRetry = canRetry,
            canCancel = canCancel,
        )
    }

    @Test
    fun backupHostStartsOnLockedGalleryAndRoutesSectionsAndRequests() {
        var unlocks = 0
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupScreen(
                    state = BackupUiState(),
                    callbacks = BackupCallbacks(onUnlockGallery = { unlocks++ }),
                )
            }
        }
        for (label in listOf("Backup Gallery", "Queue", "Rules", "Destinations", "Connection", "Recovery")) {
            rule.onNodeWithText(label).assertExists()
        }
        rule.onNodeWithText("Backup Gallery is locked").assertExists()
        rule.onNodeWithText("Unlock Backup Gallery").performClick()
        assertThat(unlocks).isEqualTo(1)
        assertThat(rule.onAllNodesWithText("Confirmed backups").fetchSemanticsNodes()).isEmpty()

        // Every section is gated while locked: no protected rows, controls or setup content.
        for ((tab, forbidden) in listOf(
            "Queue" to listOf("No backup work items", "Pause queue"),
            "Rules" to listOf("Automatic backup rules", "New rule"),
            "Destinations" to listOf("No eligible destination", "Refresh destinations"),
            "Connection" to listOf("Telegram connection", "Connect Telegram"),
            "Recovery" to listOf("Archive scans", "Scan destination"),
        )) {
            rule.onNodeWithText(tab).performClick()
            rule.waitForIdle()
            rule.onNodeWithText(
                if (tab == "Recovery") "Backup recovery is locked" else "Backup Gallery is locked",
            ).assertExists()
            for (text in forbidden) {
                assertThat(rule.onAllNodesWithText(text).fetchSemanticsNodes()).isEmpty()
            }
        }
        rule.onNodeWithText("Backup Gallery").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Backup Gallery is locked").assertExists()
        assertThat(rule.onAllNodesWithText("Confirmed backups").fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun unlockedHostRoutesAllSections() {
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupScreen(
                    state = BackupUiState(gate = unlockedGate()),
                    callbacks = BackupCallbacks(),
                )
            }
        }
        rule.onNodeWithText("Confirmed backups").assertExists()
        rule.onNodeWithText("Queue").performClick()
        rule.onNodeWithText("No backup work items").assertExists()
        rule.onNodeWithText("Rules").performClick()
        rule.onNodeWithText("Automatic backup rules").assertExists()
        rule.onNodeWithText("Destinations").performClick()
        rule.onNodeWithText("No eligible destination").assertExists()
        rule.onNodeWithText("Connection").performClick()
        rule.onNodeWithText("Telegram connection").assertExists()
        rule.onNodeWithText("Recovery").performClick()
        rule.onNodeWithText("Archive scans").assertExists()
    }

    @Test
    fun sectionRequestOpensRequestedSectionAndIsConsumed() {
        var consumed = 0
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupScreen(
                    state = BackupUiState(),
                    callbacks = BackupCallbacks(),
                    sectionRequest = BackupRoute.RULES,
                    onSectionRequestConsumed = { consumed++ },
                )
            }
        }
        rule.waitForIdle()
        // The requested section is selected, but locked sections still render only the gate.
        rule.onNodeWithText("Backup Gallery is locked").assertExists()
        assertThat(rule.onAllNodesWithText("Automatic backup rules").fetchSemanticsNodes()).isEmpty()
        assertThat(consumed).isEqualTo(1)
    }

    @Test
    fun lockedRestoredSectionShowsOnlyGate() {
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupScreen(
                    state = BackupUiState(
                        gate = BackupAuthUiState(gateState = GateState.LOCKED),
                        destinations = listOf(backupTestDestination()),
                        workItems = listOf(workUi()),
                        rules = listOf(sampleRule(id = "rule-secret", name = "Private rule")),
                    ),
                    callbacks = BackupCallbacks(),
                    initialSection = BackupSection.QUEUE,
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Backup Gallery is locked").assertExists()
        assertThat(rule.onAllNodesWithText("Holiday.jpg").fetchSemanticsNodes()).isEmpty()
        assertThat(rule.onAllNodesWithText("No backup work items").fetchSemanticsNodes()).isEmpty()
        rule.onNodeWithText("Rules").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Backup Gallery is locked").assertExists()
        assertThat(rule.onAllNodesWithText("Private rule").fetchSemanticsNodes()).isEmpty()
        assertThat(rule.onAllNodesWithText("Automatic backup rules").fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun connectionScreenCoversAllAuthStatesAndTransientInputs() {
        var state by mutableStateOf(AuthUiState(state = AuthFlowState.DISCONNECTED))
        val calls = mutableListOf<String>()
        val callbacks = BackupCallbacks(
            onBeginAuthorization = { calls += "begin" },
            onSubmitPhoneNumber = { calls += "phone:$it" },
            onSubmitEmailAddress = { calls += "email:$it" },
            onSubmitEmailCode = { calls += "emailCode:$it" },
            onSubmitVerificationCode = { calls += "code:$it" },
            onSubmitPassword = { calls += "password:$it" },
            onCancelAuthorization = { calls += "cancel" },
            onLogout = { calls += "logout" },
            onRefreshAuth = { calls += "refresh" },
        )
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupConnectionScreen(auth = state, callbacks = callbacks, gate = unlockedGate())
            }
        }
        val expectedLabels = mapOf(
            AuthFlowState.DISCONNECTED to "Not connected",
            AuthFlowState.WAITING_PHONE_NUMBER to "Waiting for phone number",
            AuthFlowState.WAITING_EMAIL_ADDRESS to "Waiting for email address",
            AuthFlowState.WAITING_EMAIL_CODE to "Waiting for email code",
            AuthFlowState.WAITING_CODE to "Waiting for verification code",
            AuthFlowState.WAITING_PASSWORD to "Waiting for Telegram password",
            AuthFlowState.CONNECTED to "Connected",
            AuthFlowState.SESSION_EXPIRED to "Session expired",
            AuthFlowState.SESSION_REVOKED to "Session revoked",
            AuthFlowState.CANCELLED to "Authorization cancelled",
            AuthFlowState.UNAVAILABLE to "Telegram integration unavailable",
        )
        for ((flow, label) in expectedLabels) {
            state = AuthUiState(state = flow)
            rule.waitForIdle()
            rule.onNodeWithText(label).assertExists()
        }

        state = AuthUiState(state = AuthFlowState.DISCONNECTED)
        rule.waitForIdle()
        rule.onNodeWithText("Connect Telegram").performScrollTo().performClick()
        assertThat(calls).contains("begin")

        state = AuthUiState(state = AuthFlowState.WAITING_PHONE_NUMBER)
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("+15550109999")
        rule.onNodeWithText("Continue").performScrollTo().performClick()
        assertThat(calls).contains("phone:+15550109999")
        rule.onNodeWithText("Cancel").performScrollTo().performClick()
        assertThat(calls).contains("cancel")

        state = AuthUiState(state = AuthFlowState.WAITING_EMAIL_ADDRESS)
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("user@example.com")
        rule.onNodeWithText("Continue").performScrollTo().performClick()
        assertThat(calls).contains("email:user@example.com")

        state = AuthUiState(state = AuthFlowState.WAITING_EMAIL_CODE)
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("654321")
        rule.onNodeWithText("Verify").performScrollTo().performClick()
        assertThat(calls).contains("emailCode:654321")

        state = AuthUiState(state = AuthFlowState.WAITING_CODE)
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("123456")
        rule.onNodeWithText("Verify").performScrollTo().performClick()
        assertThat(calls).contains("code:123456")

        state = AuthUiState(state = AuthFlowState.WAITING_PASSWORD)
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("synthetic-password")
        rule.onNodeWithText("Submit password").performScrollTo().performClick()
        assertThat(calls).contains("password:synthetic-password")

        state = AuthUiState(
            state = AuthFlowState.UNAVAILABLE,
            safeDetail = "This phone number is not registered with Telegram; FCG does not create new Telegram accounts",
        )
        rule.waitForIdle()
        assertThat(
            rule.onAllNodesWithText(
                "This build has no usable Telegram credentials or gateway. Connection stays unavailable and no upload can be queued until a configured integration is provided.",
            ).fetchSemanticsNodes(),
        ).isEmpty()
        rule.onNodeWithText("Reset sign-in").performScrollTo().performClick()
        assertThat(calls.count { it == "cancel" }).isEqualTo(2)

        state = AuthUiState(state = AuthFlowState.CONNECTED, accountRef = "fake-account-1")
        rule.waitForIdle()
        rule.onNodeWithText("Connected locally").performScrollTo().assertExists()
        rule.onNodeWithText("Disconnect locally…").performScrollTo().performClick()
        rule.onNodeWithText("Disconnect Telegram locally?").assertExists()
        rule.onNodeWithText("Disconnect").performClick()
        assertThat(calls).contains("logout")
        rule.onNodeWithText("Refresh status").performScrollTo().performClick()
        assertThat(calls).contains("refresh")
    }

    @Test
    fun connectionScreenReportsStructuredUnavailableReasonWithoutGenericBanner() {
        var state by mutableStateOf(
            AuthUiState(
                state = AuthFlowState.UNAVAILABLE,
                unavailableReason = AuthUnavailableReason.NOT_CONFIGURED,
                safeDetail = "This build was compiled without Telegram API credentials (FCG_TELEGRAM_API_ID and FCG_TELEGRAM_API_HASH). Telegram backup is unavailable and no network request was made.",
            ),
        )
        var cancels = 0
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupConnectionScreen(
                    auth = state,
                    callbacks = BackupCallbacks(onCancelAuthorization = { cancels++ }),
                    gate = unlockedGate(),
                )
            }
        }
        rule.onNodeWithText("Telegram credentials not configured").assertExists()
        assertThat(
            rule.onAllNodesWithText(
                "This build was compiled without Telegram API credentials (FCG_TELEGRAM_API_ID and FCG_TELEGRAM_API_HASH). Telegram backup is unavailable and no network request was made.",
            ).fetchSemanticsNodes(),
        ).isNotEmpty()
        assertThat(
            rule.onAllNodesWithText("Telegram integration unavailable").fetchSemanticsNodes(),
        ).isEmpty()
        assertThat(
            rule.onAllNodesWithText(
                "This build has no usable Telegram credentials or gateway. Connection stays unavailable and no upload can be queued until a configured integration is provided.",
            ).fetchSemanticsNodes(),
        ).isEmpty()
        rule.onNodeWithText("Reset sign-in").assertDoesNotExist()
        assertThat(cancels).isEqualTo(0)

        state = AuthUiState(
            state = AuthFlowState.UNAVAILABLE,
            unavailableReason = AuthUnavailableReason.INITIALIZING,
            safeDetail = "The Telegram session is initializing",
        )
        rule.waitForIdle()
        rule.onNodeWithText("Telegram is initializing").assertExists()
        rule.onNodeWithText("Reset sign-in").assertDoesNotExist()

        state = AuthUiState(
            state = AuthFlowState.UNAVAILABLE,
            unavailableReason = AuthUnavailableReason.QR_CONFIRMATION_REQUIRED,
            safeDetail = "Telegram requested QR confirmation on another device; use phone number sign-in",
        )
        rule.waitForIdle()
        rule.onNodeWithText("Telegram QR confirmation required").assertExists()
        rule.onNodeWithText("Reset sign-in").performScrollTo().performClick()
        assertThat(cancels).isEqualTo(1)
    }

    @Test
    fun destinationsScreenShowsEligibilityCapabilitiesAndSelection() {
        val active = backupTestDestination(id = "dst_active").copy(activeForNewWork = true)
        val ineligible = backupTestDestination(
            id = "dst_bad",
            canPost = false,
            availability = DestinationAvailability.PERMISSION_DENIED,
            active = false,
        ).copy(displayName = "Blocked synthetic destination")
        val selected = mutableListOf<DestinationId>()
        var refresh = 0
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupDestinationsScreen(
                    state = BackupUiState(gate = unlockedGate(), destinations = listOf(active, ineligible)),
                    callbacks = BackupCallbacks(
                        onRefreshDestinations = { refresh++ },
                        onSelectDestination = { selected += it },
                    ),
                )
            }
        }
        rule.onNodeWithText("Refresh destinations").performClick()
        assertThat(refresh).isEqualTo(1)
        rule.onNodeWithText("Synthetic test destination").assertExists()
        rule.onNodeWithText("Blocked synthetic destination").assertExists()
        rule.onNodeWithText("ACTIVE").assertExists()
        rule.onNodeWithText("Selected for new backups and verified for new work.").assertExists()
        assertThat(rule.onAllNodesWithText("Provider: fake-test-double · Account: fake-account-1").fetchSemanticsNodes()).isNotEmpty()
        assertThat(rule.onAllNodesWithText("Remote delete: Yes").fetchSemanticsNodes()).isNotEmpty()
        assertThat(rule.onAllNodesWithText("Maximum upload: 9.54 MB").fetchSemanticsNodes()).isNotEmpty()
        rule.onAllNodesWithText("Use for new backups").fetchSemanticsNodes().let { nodes ->
            assertThat(nodes).hasSize(1)
        }
    }

    @Test
    fun rulesScreenCreatesConfirmsEnableDeletesAndRunsOptIn() {
        var rules by mutableStateOf(emptyList<com.fcg.core.model.BackupRule>())
        var optIns = 0
        val enabledCalls = mutableListOf<Triple<String, Boolean, Boolean>>()
        val deleted = mutableListOf<String>()
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupRulesScreen(
                    state = BackupUiState(gate = unlockedGate(), rules = rules),
                    callbacks = BackupCallbacks(
                        onRunExistingMediaOptIn = { optIns++ },
                        onSetRuleEnabled = { id, enabled, confirmed -> enabledCalls += Triple(id.value, enabled, confirmed) },
                        onDeleteRule = { deleted += it.value },
                    ),
                )
            }
        }
        rule.onNodeWithText("No backup rules").assertExists()
        rule.onNodeWithText("Run existing-media opt-in now").performScrollTo().performClick()
        assertThat(optIns).isEqualTo(1)
        rule.onNodeWithText("New rule").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("New backup rule").assertExists()
        rule.onNodeWithText("Save rule").assertExists()
        rule.onNodeWithContentDescription("Close rule editor").performClick()

        rules = listOf(sampleRule(id = "rule-1", name = "Camera photos", enabled = false, confirmed = false))
        rule.waitForIdle()
        rule.onNodeWithText("Camera photos").assertExists()
        rule.onNodeWithText("Off").assertExists()
        rule.onNodeWithText("Edit").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Edit backup rule").assertExists()
        rule.onNodeWithContentDescription("Close rule editor").performClick()

        // Toggle switch opens explicit confirmation dialog.
        rule.onNodeWithText("Camera photos").performScrollTo()
        rule.onAllNodes(androidx.compose.ui.test.isToggleable())[0].performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Enable automatic backup rule?").assertExists()
        rule.onNodeWithText("Enable rule").performClick()
        assertThat(enabledCalls).containsExactly(Triple("rule-1", true, true))

        rule.onNodeWithText("Delete").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete backup rule?").assertExists()
        rule.onNodeWithText("Delete rule").performClick()
        assertThat(deleted).containsExactly("rule-1")
    }

    @Test
    fun queueScreenShowsPauseResumeAndWorkControls() {
        var paused by mutableStateOf(false)
        var pauseCalls = 0
        var resumeCalls = 0
        var retries = 0
        var cancels = 0
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupQueueScreen(
                    state = BackupUiState(
                        gate = unlockedGate(),
                        queuePaused = paused,
                        workItems = listOf(workUi(id = "w-1")),
                        destinations = listOf(backupTestDestination()),
                    ),
                    callbacks = BackupCallbacks(
                        onPauseQueue = { pauseCalls++; paused = true },
                        onResumeQueue = { resumeCalls++; paused = false },
                        onRetryWork = { retries++ },
                        onCancelWork = { cancels++ },
                    ),
                )
            }
        }
        rule.onNodeWithText("Holiday.jpg").assertExists()
        rule.onNodeWithText("Backup · Failed").assertExists()
        rule.onNodeWithText("This item stopped with a failure. Review the message before retrying.").assertExists()
        rule.onNodeWithText("Retry").performScrollTo().performClick()
        rule.onNodeWithText("Cancel item").performScrollTo().performClick()
        assertThat(retries).isEqualTo(1)
        assertThat(cancels).isEqualTo(1)

        rule.onNodeWithText("Pause queue").performClick()
        rule.waitForIdle()
        assertThat(pauseCalls).isEqualTo(1)
        rule.onNodeWithText("Queue is paused. Paused items will not run until you resume.").assertExists()
        rule.onNodeWithText("Resume queue").performClick()
        rule.waitForIdle()
        assertThat(resumeCalls).isEqualTo(1)
        rule.onNodeWithText("Pause queue").assertExists()
    }

    @Test
    fun unlockedGalleryShowsConfirmedOnlyFiltersSelectionAndDetailsActions() {
        val photo = record("rb-photo", name = "Alpha.jpg")
        val file = record("rb-file", name = "Doc.pdf", mime = "application/pdf")
        var state by mutableStateOf(
            BackupUiState(
                gate = unlockedGate(),
                destinations = listOf(backupTestDestination()),
                confirmedBackups = listOf(
                    BackupGalleryQuerying.itemFor(photo, localCopyInCatalogue = true),
                    BackupGalleryQuerying.itemFor(file, localCopyInCatalogue = false),
                ),
                backupGalleryLoadedOnce = true,
            ),
        )
        val calls = mutableListOf<String>()
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupGalleryScreen(
                    state = state,
                    callbacks = BackupCallbacks(
                        onOpenBackupDetails = { id -> calls += "details:${id.value}"; state = state.copy(backupDetailsId = id) },
                        onCloseBackupDetails = { calls += "close-details"; state = state.copy(backupDetailsId = null) },
                        onSetBackupCategory = { filter -> calls += "category:${filter.name}"; state = state.copy(backupQuery = state.backupQuery.copy(category = filter)) },
                        onClearBackupFilters = { calls += "clear-filters"; state = state.copy(backupQuery = BackupGalleryQuery()) },
                        onSetBackupSelectionMode = { enabled ->
                            calls += "select-mode:$enabled"
                            state = state.copy(backupSelectionMode = enabled, selectedBackupIds = if (enabled) state.selectedBackupIds else emptySet())
                        },
                        onToggleBackupSelected = { id ->
                            calls += "toggle:${id.value}"
                            state = state.copy(selectedBackupIds = state.selectedBackupIds + id, backupSelectionMode = true)
                        },
                        onClearBackupSelection = { calls += "clear-selection"; state = state.copy(backupSelectionMode = false, selectedBackupIds = emptySet()) },
                        onPrepareRestore = { ids -> calls += "restore:${ids.joinToString { it.value }}" },
                        onOpenRemoteViewer = { id -> calls += "viewer:${id.value}" },
                        onVerifyRemote = { id -> calls += "verify:${id.value}" },
                        onDeleteRemoteCopy = { id -> calls += "delete:${id.value}" },
                    ),
                )
            }
        }
        rule.onNodeWithText("Confirmed backups").assertExists()
        rule.onNodeWithText("2 item(s) confirmed by Telegram · 2 shown").assertExists()
        rule.onNodeWithText("Alpha.jpg").assertExists()
        rule.onNodeWithText("Doc.pdf").assertExists()

        rule.onNodeWithText("Photos").performScrollTo().performClick()
        rule.waitForIdle()
        assertThat(calls).contains("category:PHOTOS")
        rule.onNodeWithText("Clear search and filters").performScrollTo().performClick()
        rule.waitForIdle()
        assertThat(calls).contains("clear-filters")

        // Open details sheet and verify separation copy plus delete confirmation.
        rule.onNodeWithText("Alpha.jpg").performScrollTo().performClick()
        rule.waitForIdle()
        assertThat(calls).contains("details:rb-photo")
        rule.onNodeWithText("Confirmed remote backup").assertExists()
        rule.onNodeWithText("The local copy and Telegram copy are separate. Hiding affects Local Gallery visibility; deleting a local file never deletes the Telegram copy; deleting the Telegram copy never deletes local files.").assertExists()
        rule.onNodeWithText("View remote copy").performScrollTo().performClick()
        assertThat(calls).contains("viewer:rb-photo")
        rule.onNodeWithText("Verify remote copy").performScrollTo().performClick()
        assertThat(calls).contains("verify:rb-photo")
        rule.onNodeWithText("Delete Telegram remote copy…").performScrollTo().performClick()
        rule.waitForIdle()
        assertThat(calls).contains("close-details")
        rule.onNodeWithText("Delete Telegram remote copy?").assertExists()
        rule.onNodeWithText("Delete remote copy").performClick()
        assertThat(calls).contains("delete:rb-photo")
    }

    @Test
    fun gallerySelectionModeShowsSelectionBarAndRestoreAction() {
        val photo = record("rb-photo", name = "Alpha.jpg")
        val ids = mutableListOf<List<RemoteBackupId>>()
        var cleared = 0
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupGalleryScreen(
                    state = BackupUiState(
                        gate = unlockedGate(),
                        confirmedBackups = listOf(BackupGalleryQuerying.itemFor(photo, localCopyInCatalogue = false)),
                        backupGalleryLoadedOnce = true,
                        backupSelectionMode = true,
                        selectedBackupIds = setOf(photo.id),
                        cacheStates = mapOf(photo.id to CacheEntryState.Cached(File("/tmp/cached"), 1_000L, 1_700_000_000_000L, 1_700_000_000_000L, null)),
                    ),
                    callbacks = BackupCallbacks(
                        onPrepareRestore = { ids += it },
                        onClearBackupSelection = { cleared++ },
                    ),
                )
            }
        }
        rule.onNodeWithText("1 backup(s) selected").assertExists()
        rule.onNodeWithContentDescription("Alpha.jpg, Photo, 1000 B, Remote copy only, Integrity: SHA-256 verified, Selected").assertExists()
        rule.onNodeWithText("Restore selected").performScrollTo().performClick()
        assertThat(ids).containsExactly(listOf(photo.id))
        rule.onNodeWithText("Clear selection").performScrollTo().performClick()
        assertThat(cleared).isEqualTo(1)
    }

    @Test
    fun manualBackupSheetPreflightReadyBlockedAndFinishedStates() {
        val item = testItem("m-1", "Holiday.jpg", size = 1_000L)
        val destination = backupTestDestination().copy(activeForNewWork = true)
        var plan by mutableStateOf(
            ManualBackupUiState(
                items = listOf(ManualBackupItemUi(item, PreflightOutcome.Ready)),
                destination = destination,
                destinationProblem = null,
            ),
        )
        var confirmCalls = 0
        var dismissCalls = 0
        rule.setContent {
            FcgTheme(darkTheme = false) {
                ManualBackupSheet(
                    plan = plan,
                    callbacks = BackupCallbacks(
                        onConfirmManualBackup = { confirmCalls++ },
                        onDismissManualBackup = { dismissCalls++ },
                    ),
                )
            }
        }
        rule.onNodeWithText("Back up selected items").assertExists()
        rule.onNodeWithText("Holiday.jpg").assertExists()
        rule.onNodeWithText("Ready").assertExists()
        rule.onNodeWithText("Queue backup").performScrollTo().performClick()
        assertThat(confirmCalls).isEqualTo(1)

        plan = ManualBackupUiState(
            items = listOf(
                ManualBackupItemUi(
                    item,
                    PreflightOutcome.Blocked(ErrorCategory.LOCAL_SOURCE_MISSING, "Local original is missing"),
                ),
            ),
            destination = null,
            destinationProblem = "No active backup destination. Connect Telegram and select a destination first.",
        )
        rule.waitForIdle()
        rule.onNodeWithText("No active backup destination. Connect Telegram and select a destination first.").assertExists()
        rule.onNodeWithText("Blocked: The local original is missing or inaccessible.").assertExists()
        rule.onNodeWithText("Local original is missing").assertExists()
        rule.onNodeWithText("Nothing ready to queue").assertExists()

        plan = plan.copy(
            items = listOf(ManualBackupItemUi(item, PreflightOutcome.Ready, result = "Queued for backup")),
            destination = destination,
            destinationProblem = null,
            finished = true,
            summary = "Queued 1 item(s) for backup. Originals are uploaded unchanged; nothing is compressed or split.",
        )
        rule.waitForIdle()
        rule.onNodeWithText("Queued for backup").assertExists()
        rule.onNodeWithText("Queued 1 item(s) for backup. Originals are uploaded unchanged; nothing is compressed or split.").assertExists()
        rule.onNodeWithText("Done").performScrollTo().performClick()
        assertThat(dismissCalls).isEqualTo(1)
    }

    @Test
    fun restoreSheetTargetsDuplicateConfirmationAndOutcomes() {
        val record = record("rb-1", name = "Holiday.jpg")
        var plan by mutableStateOf(
            RestorePlanUi(
                backupIds = listOf(record.id),
                records = listOf(record),
                targetOption = RestoreTargetOption.GALLERY_LOCATION,
                preflightByBackup = mapOf(record.id to PreflightOutcome.Ready),
            ),
        )
        var outcomes by mutableStateOf(emptyMap<RemoteBackupId, String>())
        val calls = mutableListOf<String>()
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupRestoreSheet(
                    plan = plan,
                    outcomes = outcomes,
                    callbacks = BackupCallbacks(
                        onUpdateRestoreTarget = { option -> calls += "target:${option.name}" },
                        onSetRestoreExplicitDuplicate = { enabled -> calls += "duplicate:$enabled" },
                        onConfirmRestore = { calls += "confirm" },
                        onDismissRestore = { calls += "dismiss" },
                    ),
                )
            }
        }
        rule.onNodeWithText("Restore confirmed backups").assertExists()
        rule.onNodeWithText("Ready — 1000 B will be restored").assertExists()
        rule.onNodeWithText("Queue 1 restore(s)").performScrollTo().performClick()
        assertThat(calls).contains("confirm")
        rule.onNodeWithText("Downloads folder").performScrollTo().performClick()
        assertThat(calls).contains("target:DOWNLOADS")

        plan = plan.copy(
            duplicateRiskIds = setOf(record.id),
            preflightByBackup = mapOf(
                record.id to PreflightOutcome.Blocked(
                    ErrorCategory.LOCAL_DESTINATION_CONFLICT,
                    "This remote item was already restored to this location",
                ),
            ),
        )
        rule.waitForIdle()
        rule.onNodeWithText("One or more items were already restored to this target location. By default they are blocked to avoid duplicates.").performScrollTo().assertExists()
        rule.onNodeWithText("Queue 0 restore(s)").performScrollTo().assertExists()
        rule.onNodeWithText("I understand and want to restore duplicate copies anyway").performScrollTo().performClick()
        assertThat(calls).contains("duplicate:true")

        outcomes = mapOf(record.id to "Queued for restore")
        rule.waitForIdle()
        rule.onNodeWithText("Queued for restore").performScrollTo().assertExists()
        rule.onNodeWithText("Done").performScrollTo().performClick()
        assertThat(calls).contains("dismiss")
    }

    @Test
    fun remoteViewerRequiresExplicitFetchAndSeparatesCacheActions() {
        val record = record("rb-1", name = "Doc.pdf", mime = "application/pdf")
        val viewer = RemoteViewerState(backupId = record.id, record = record)
        var cacheState by mutableStateOf<CacheEntryState?>(null)
        val calls = mutableListOf<String>()
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupRemoteViewerScreen(
                    viewer = viewer,
                    cacheState = cacheState,
                    callbacks = BackupCallbacks(
                        onCloseRemoteViewer = { calls += "close" },
                        onRequestRemoteFetch = { calls += "fetch" },
                        onCancelRemoteFetch = { calls += "cancel" },
                        onEvictCachedBackup = { calls += "evict:${it.value}" },
                    ),
                )
            }
        }
        rule.onNodeWithText("Doc.pdf").assertExists()
        rule.onNodeWithText("Confirmed remote backup · File").assertExists()
        rule.onNodeWithText("Download original for viewing").performScrollTo().performClick()
        assertThat(calls).contains("fetch")
        rule.onNodeWithText("No remote thumbnail or stream is loaded automatically. The Backup Gallery remains metadata-only until you request an on-demand fetch into the bounded app-private cache.").assertExists()

        cacheState = CacheEntryState.Downloading(bytesDownloaded = 250L, totalBytes = 1_000L)
        rule.waitForIdle()
        rule.onNodeWithText("Reported bytes: 250 B of 1000 B").performScrollTo().assertExists()
        rule.onNodeWithText("Cancel download").performScrollTo().performClick()
        assertThat(calls).contains("cancel")

        val cachedFile = File.createTempFile("viewer", ".pdf").apply { deleteOnExit() }
        cacheState = CacheEntryState.Cached(cachedFile, 1_000L, 1_700_000_000_000L, 1_700_000_000_000L, null)
        rule.waitForIdle()
        rule.onNodeWithText("Cached locally in FCG's app-private cache · 1000 B · verified before display. This is not a restored file.").performScrollTo().assertExists()
        rule.onNodeWithText("This original is a general file. FCG cached it after your explicit request and can show its metadata here. Opening arbitrary file types is outside this viewer.").performScrollTo().assertExists()
        rule.onNodeWithText("Remove from app cache").performScrollTo().performClick()
        assertThat(calls).contains("evict:rb-1")

        cacheState = CacheEntryState.Failed(ErrorCategory.NETWORK_UNAVAILABLE, "Offline")
        rule.waitForIdle()
        rule.onNodeWithText("Download failed: No internet connection is available. This item will wait. — Offline").performScrollTo().assertExists()
        rule.onNodeWithText("Retry download").performScrollTo().performClick()
        assertThat(calls.count { it == "fetch" }).isEqualTo(2)

        cacheState = CacheEntryState.Cancelled
        rule.waitForIdle()
        rule.onNodeWithText("The download was cancelled and no partial file was kept. The remote backup is unchanged.").performScrollTo().assertExists()
        rule.onNodeWithContentDescription("Close remote viewer").performClick()
        assertThat(calls).contains("close")
    }

    @Test
    fun recoveryScreenShowsScanAvailabilityAndDeletionConfirmation() {
        val scan = ArchiveScanRecord(
            id = com.fcg.core.model.ArchiveScanId("scan-1"),
            destinationId = DestinationId("dst_test"),
            state = ArchiveScanState.IN_PROGRESS,
            startedAtMillis = 1_700_000_000_000L,
            completedAtMillis = null,
            nextPageToken = "page-2",
            pagesScanned = 1,
            itemsSeen = 3,
            itemsReconstructed = 1,
            lastErrorCategory = null,
            redactedDetail = null,
            updatedAtMillis = 1_700_000_000_000L,
        )
        val unavailable = record("rb-u", name = "Missing.jpg").copy(
            status = RemoteBackupStatus.REMOTE_UNAVAILABLE,
            confirmedAtMillis = 1_700_000_000_000L,
        )
        val deleted = record("rb-d", name = "Deleted.jpg").copy(
            status = RemoteBackupStatus.DELETED_REMOTE,
            confirmedAtMillis = 1_700_000_000_000L,
        )
        val calls = mutableListOf<String>()
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupRecoveryScreen(
                    state = BackupUiState(
                        gate = unlockedGate(),
                        destinations = listOf(backupTestDestination()),
                        recovery = RecoveryUiState(
                            scanRecords = listOf(scan),
                            unavailable = listOf(unavailable),
                            deletedRemote = listOf(deleted),
                        ),
                    ),
                    callbacks = BackupCallbacks(
                        onStartArchiveScan = { calls += "scan" },
                        onReconcileAvailability = { calls += "reconcile" },
                        onResumeArchiveScan = { calls += "resume:${it.value}" },
                        onVerifyRemote = { calls += "verify:${it.value}" },
                        onDeleteRemoteCopy = { calls += "delete:${it.value}" },
                    ),
                )
            }
        }
        rule.onNodeWithText("Scan destination").performClick()
        rule.onNodeWithText("Check availability").performClick()
        assertThat(calls).containsAtLeast("scan", "reconcile")
        rule.onNodeWithText("In progress").assertExists()
        rule.onNodeWithText("Pages scanned: 1 · Items seen: 3 · Reconstructed: 1").assertExists()
        rule.onNodeWithText("Resume interrupted scan").performScrollTo().performClick()
        assertThat(calls).contains("resume:scan-1")
        rule.onNodeWithText("Missing.jpg").performScrollTo().assertExists()
        rule.onNodeWithText("Verify remote").performScrollTo().performClick()
        assertThat(calls).contains("verify:rb-u")
        rule.onAllNodesWithText("Delete remote…")[0].performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete Telegram remote copy?").assertExists()
        rule.onNodeWithText("Delete remote copy").performClick()
        assertThat(calls).contains("delete:rb-u")
        rule.onNodeWithText("Deleted.jpg").performScrollTo().assertExists()
        rule.onNodeWithText("DELETED_REMOTE is terminal · 1000 B · last verified Unknown date").assertExists()
    }

    @Test
    fun lockedRecoveryNeverShowsRecoveryData() {
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupRecoveryScreen(
                    state = BackupUiState(
                        gate = BackupAuthUiState(gateState = GateState.LOCKED),
                        recovery = RecoveryUiState(
                            unavailable = listOf(record("rb-secret", name = "Private.jpg")),
                        ),
                    ),
                    callbacks = BackupCallbacks(),
                )
            }
        }
        rule.onNodeWithText("Backup recovery is locked").assertExists()
        assertThat(rule.onAllNodesWithText("Private.jpg").fetchSemanticsNodes()).isEmpty()
        assertThat(rule.onAllNodesWithText("Unavailable remote backups").fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun lockedQueueRulesAndDestinationsHideProtectedDataAndLocalStateClearsOnLock() {
        var gate by mutableStateOf(unlockedGate())
        var queueCalls = 0
        var ruleCalls = 0
        var destinationCalls = 0
        rule.setContent {
            FcgTheme(darkTheme = false) {
                Column {
                    BackupQueueScreen(
                        state = BackupUiState(
                            gate = gate,
                            workItems = listOf(workUi()),
                            destinations = listOf(backupTestDestination()),
                        ),
                        callbacks = BackupCallbacks(
                            onPauseQueue = { queueCalls++ },
                            onResumeQueue = { queueCalls++ },
                            onRetryWork = { queueCalls++ },
                            onCancelWork = { queueCalls++ },
                        ),
                    )
                    BackupRulesScreen(
                        state = BackupUiState(
                            gate = gate,
                            rules = listOf(sampleRule(id = "rule-1", name = "Camera photos")),
                        ),
                        callbacks = BackupCallbacks(
                            onSaveRule = { _, _ -> ruleCalls++ },
                            onSetRuleEnabled = { _, _, _ -> ruleCalls++ },
                            onDeleteRule = { ruleCalls++ },
                            onRunExistingMediaOptIn = { ruleCalls++ },
                        ),
                    )
                    BackupDestinationsScreen(
                        state = BackupUiState(gate = gate, destinations = listOf(backupTestDestination())),
                        callbacks = BackupCallbacks(
                            onRefreshDestinations = { destinationCalls++ },
                            onSelectDestination = { destinationCalls++ },
                        ),
                    )
                }
            }
        }
        rule.onNodeWithText("Holiday.jpg").performScrollTo().assertExists()
        rule.onNodeWithText("New rule").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("New backup rule").assertExists()

        gate = BackupAuthUiState(gateState = GateState.LOCKED)
        rule.waitForIdle()
        assertThat(rule.onAllNodesWithText("Backup Gallery is locked").fetchSemanticsNodes()).isNotEmpty()
        assertThat(rule.onAllNodesWithText("Holiday.jpg").fetchSemanticsNodes()).isEmpty()
        assertThat(rule.onAllNodesWithText("Pause queue").fetchSemanticsNodes()).isEmpty()
        assertThat(rule.onAllNodesWithText("Camera photos").fetchSemanticsNodes()).isEmpty()
        assertThat(rule.onAllNodesWithText("Automatic backup rules").fetchSemanticsNodes()).isEmpty()
        assertThat(rule.onAllNodesWithText("New backup rule").fetchSemanticsNodes()).isEmpty()
        assertThat(rule.onAllNodesWithText("Synthetic test destination").fetchSemanticsNodes()).isEmpty()
        assertThat(rule.onAllNodesWithText("Refresh destinations").fetchSemanticsNodes()).isEmpty()
        assertThat(queueCalls).isEqualTo(0)
        assertThat(ruleCalls).isEqualTo(0)
        assertThat(destinationCalls).isEqualTo(0)

        // Unlocking again starts with local editor state cleared.
        gate = unlockedGate()
        rule.waitForIdle()
        rule.onNodeWithText("Holiday.jpg").performScrollTo().assertExists()
        rule.onNodeWithText("Camera photos").performScrollTo().assertExists()
        assertThat(rule.onAllNodesWithText("Backup Gallery is locked").fetchSemanticsNodes()).isEmpty()
        assertThat(rule.onAllNodesWithText("New backup rule").fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun lockingConnectionScreenClearsTransientSensitiveInputs() {
        var gate by mutableStateOf(unlockedGate())
        var auth by mutableStateOf(AuthUiState(state = AuthFlowState.WAITING_PHONE_NUMBER))
        val calls = mutableListOf<String>()
        rule.setContent {
            FcgTheme(darkTheme = false) {
                BackupConnectionScreen(
                    auth = auth,
                    callbacks = BackupCallbacks(onSubmitPhoneNumber = { calls += it }),
                    gate = gate,
                )
            }
        }
        rule.onNode(hasSetTextAction()).performTextInput("+15550109999")
        rule.onNodeWithText("Continue").performScrollTo().performClick()
        assertThat(calls).containsExactly("+15550109999")

        gate = BackupAuthUiState(gateState = GateState.LOCKED)
        rule.waitForIdle()
        rule.onNodeWithText("Backup Gallery is locked").assertExists()
        assertThat(rule.onAllNodesWithText("Waiting for phone number").fetchSemanticsNodes()).isEmpty()
        assertThat(rule.onAllNodesWithText("Continue").fetchSemanticsNodes()).isEmpty()

        gate = unlockedGate()
        rule.waitForIdle()
        rule.onNodeWithText("Waiting for phone number").assertExists()
        rule.onNode(hasSetTextAction()).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")),
        )
    }

    @Test
    fun cacheSummaryAndLockedGateStatesRenderTruthfully() {
        rule.setContent {
            FcgTheme(darkTheme = false) {
                Column {
                    LockedBackupGatePanel(
                        gate = BackupAuthUiState(
                            gateState = GateState.LOCKED_OUT,
                            lockoutRemainingMillis = 1_500L,
                        ),
                        onUnlock = {},
                    )
                }
            }
        }
        rule.onNodeWithText("Too many failed attempts. Try again in 2 seconds.").assertExists()
        rule.onNodeWithText("Unlock Backup Gallery").assertExists()
    }
}
