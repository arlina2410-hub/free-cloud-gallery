package com.fcg.app.ui.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fcg.app.AppContainer
import com.fcg.app.platform.BackupAuthController
import com.fcg.app.platform.BackupAuthUiState
import com.fcg.core.data.ArchiveReconstructionService
import com.fcg.core.data.ArchiveScanRepository
import com.fcg.core.data.BackupCoordinator
import com.fcg.core.data.BackupQueueRepository
import com.fcg.core.data.BackupRuleRepository
import com.fcg.core.data.CacheEntryState
import com.fcg.core.data.CacheFetchResult
import com.fcg.core.data.CacheUsage
import com.fcg.core.data.DeleteRemoteEnqueueResult
import com.fcg.core.data.DestinationRepository
import com.fcg.core.data.LocalMediaRepository
import com.fcg.core.data.ReconcileEnqueueResult
import com.fcg.core.data.RemoteBackupRepository
import com.fcg.core.data.RemoteMediaCache
import com.fcg.core.data.RestoreEnqueueResult
import com.fcg.core.data.RestoreHistoryRepository
import com.fcg.core.data.UploadEnqueueResult
import com.fcg.core.data.VerifyRemoteEnqueueResult
import com.fcg.core.data.WorkControlResult
import com.fcg.core.database.ArchiveScanRecord
import com.fcg.core.database.ArchiveScanState
import com.fcg.core.model.BackupDestination
import com.fcg.core.model.BackupRule
import com.fcg.core.model.BackupRuleId
import com.fcg.core.model.DestinationId
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.LocalContentAccess
import com.fcg.core.model.LocalFolderSummary
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.model.PreflightOutcome
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.RestorePreflight
import com.fcg.core.model.RestorePreflightInput
import com.fcg.core.model.UploadPreflight
import com.fcg.core.model.WorkItemId
import com.fcg.core.model.WorkOperation
import com.fcg.core.security.BackupGalleryLockedException
import com.fcg.core.security.GateState
import com.fcg.core.security.Redactor
import com.fcg.core.security.UnlockResult
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.AuthStatus
import com.fcg.core.telegramapi.GatewayError
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.TelegramGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Presentation state holder for the P2.2 Backup surface: Telegram authorization, destinations,
 * rules, manual backup preflight, queue controls, protected Backup Gallery, remote viewer/cache,
 * restore and archive recovery. Persisted truth stays in Phase 1 repositories; this class keeps
 * only transient UI state and strips protected remote metadata from UI state whenever locked.
 */
class BackupViewModel(
    private val gateway: TelegramGateway,
    private val destinationRepository: DestinationRepository,
    private val ruleRepository: BackupRuleRepository,
    private val remoteBackupRepository: RemoteBackupRepository,
    private val localMediaRepository: LocalMediaRepository,
    private val queueRepository: BackupQueueRepository,
    private val restoreHistoryRepository: RestoreHistoryRepository,
    private val archiveReconstructionService: ArchiveReconstructionService,
    private val archiveScanRepository: ArchiveScanRepository,
    private val autoBackupIngestionService: com.fcg.core.data.AutoBackupIngestionService,
    private val remoteMediaCache: RemoteMediaCache,
    private val backupCoordinator: BackupCoordinator,
    private val localContentAccess: LocalContentAccess,
    private val authController: BackupAuthController,
    private val schedulerKick: () -> Unit = {},
    private val clearThumbnailCaches: () -> Unit = {},
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow(
        BackupUiState(
            gate = authController.state.value,
        ),
    )
    val state: StateFlow<BackupUiState> = _state.asStateFlow()

    private var confirmedRecords: List<RemoteBackupRecord> = emptyList()
    private var allRecords: List<RemoteBackupRecord> = emptyList()
    private var localNames: Map<LocalMediaId, String> = emptyMap()
    private var rawWork: List<com.fcg.core.model.WorkItem> = emptyList()
    private var messageCounter: Long = 0L
    private var viewerFetchJob: Job? = null
    private var manualConfirmJob: Job? = null
    private var restoreConfirmJob: Job? = null
    private var restoreJob: Job? = null
    private var authRefreshJob: Job? = null
    private val protectedJobs = mutableSetOf<Job>()
    private var protectedGeneration: Long = 0L
    private var lastGalleryUnlocked: Boolean = false
    private var destinationsVersion: Long = 0L
    private var rulesVersion: Long = 0L
    private var foldersVersion: Long = 0L
    private var queueRawVersion: Long = 0L
    private var queueControlVersion: Long = 0L
    private var queueViewVersion: Long = 0L
    private var galleryVersion: Long = 0L
    private var allRecordsVersion: Long = 0L
    private var recoveryVersion: Long = 0L
    private var cacheVersion: Long = 0L

    init {
        viewModelScope.launch {
            destinationRepository.observeAll().collect { destinations ->
                if (!isGalleryUnlocked()) return@collect
                destinationsVersion++
                _state.update { if (it.gate.isUnlocked) it.copy(destinations = destinations) else it }
            }
        }
        viewModelScope.launch {
            remoteBackupRepository.observeConfirmed().collect { records ->
                if (!isGalleryUnlocked()) return@collect
                val generation = protectedGeneration
                galleryVersion++
                confirmedRecords = records
                val localIds = withContext(ioDispatcher) {
                    runCatching { localMediaRepository.getAll().mapTo(HashSet()) { it.id } }.getOrDefault(emptySet())
                }
                publishGallery(localIds, generation)
            }
        }
        viewModelScope.launch {
            queueRepository.observeAll().collect { work ->
                if (!isGalleryUnlocked()) {
                    rawWork = emptyList()
                    queueRawVersion++
                    return@collect
                }
                val generation = protectedGeneration
                queueRawVersion++
                rawWork = work
                refreshQueueView(generation, queueRawVersion)
            }
        }
        viewModelScope.launch {
            remoteMediaCache.state.collect { cacheStates ->
                if (!isGalleryUnlocked()) return@collect
                val usage = remoteMediaCache.usage()
                cacheVersion++
                _state.update { current ->
                    if (current.gate.isUnlocked) {
                        current.copy(cacheStates = cacheStates, cacheUsage = usage)
                    } else {
                        current
                    }
                }
            }
        }
        viewModelScope.launch {
            authController.state.collect { auth -> syncGateState(auth) }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Lifecycle / refresh
    // ---------------------------------------------------------------------------------------------

    fun refreshForResume() {
        authController.refresh()
        if (isGalleryUnlocked()) {
            lastGalleryUnlocked = true
            _state.update { it.copy(gate = authController.state.value) }
            restoreProtectedState()
        } else {
            clearProtectedState()
        }
    }

    /** Re-evaluates local auth gate state so idle timeout/lockout expiry is reflected promptly. */
    fun refreshLocalAuthState() {
        authController.refresh()
    }

    fun dismissMessage(id: Long) {
        _state.update { current -> if (current.message?.id == id) current.copy(message = null) else current }
    }

    private fun showMessage(text: String) {
        val message = BackupMessage(id = ++messageCounter, text = Redactor.redact(text))
        _state.update { it.copy(message = message) }
    }

    private fun errorText(error: GatewayError): String {
        val base = error.category.userMessage
        val detail = error.safeDetail?.takeIf { it.isNotBlank() }?.let { Redactor.redact(it) }
        return if (detail == null || detail == base) base else "$base — $detail"
    }

    // ---------------------------------------------------------------------------------------------
    // T02 — Telegram connection and authorization
    // ---------------------------------------------------------------------------------------------

    fun refreshAuthStatus() {
        if (!isGalleryUnlocked()) {
            scrubLockedAuthState()
            return
        }
        if (_state.value.auth.refreshing || authRefreshJob?.isActive == true) return
        val generation = protectedGeneration
        authRefreshJob = launchProtected {
            if (!canPublish(generation)) return@launchProtected
            _state.update { current ->
                if (!current.gate.isUnlocked || generation != protectedGeneration) current
                else current.copy(auth = current.auth.copy(refreshing = true, error = null))
            }
            val result = try {
                gateway.authStatus()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!canPublish(generation)) return@launchProtected
            when (result) {
                is GatewayResult.Success -> applyAuthStatus(result.value, generation)
                is GatewayResult.Failure -> _state.update { current ->
                    when {
                        !current.gate.isUnlocked -> current.copy(auth = lockedAuthState())
                        generation != protectedGeneration -> current
                        else -> current.copy(
                            auth = current.auth.copy(
                                refreshing = false,
                                error = errorText(result.error),
                            ),
                        )
                    }
                }
                null -> _state.update { current ->
                    when {
                        !current.gate.isUnlocked -> current.copy(auth = lockedAuthState())
                        generation != protectedGeneration -> current
                        else -> current.copy(
                            auth = current.auth.copy(
                                refreshing = false,
                                error = "Telegram status could not be read.",
                            ),
                        )
                    }
                }
            }
        }
    }

    fun beginAuthorization() {
        if (!galleryGuard()) return
        runAuthCommand(submittingState = true) { gateway.beginAuthorization() }
    }

    /** Sensitive input is passed transiently to the gateway and never stored in UI state or logs. */
    fun submitPhoneNumber(phoneNumber: String) {
        if (!galleryGuard()) return
        if (phoneNumber.isBlank()) {
            _state.update { it.copy(auth = it.auth.copy(error = "Enter a phone number to continue.")) }
            return
        }
        runAuthCommand { gateway.submitPhoneNumber(phoneNumber) }
    }

    /** Sensitive input is passed transiently to the gateway and never stored in UI state or logs. */
    fun submitEmailAddress(emailAddress: String) {
        if (!galleryGuard()) return
        if (emailAddress.isBlank()) {
            _state.update { it.copy(auth = it.auth.copy(error = "Enter an email address to continue.")) }
            return
        }
        runAuthCommand { gateway.submitEmailAddress(emailAddress) }
    }

    /** Sensitive input is passed transiently to the gateway and never stored in UI state or logs. */
    fun submitEmailCode(code: String) {
        if (!galleryGuard()) return
        if (code.isBlank()) {
            _state.update { it.copy(auth = it.auth.copy(error = "Enter the email verification code.")) }
            return
        }
        runAuthCommand { gateway.submitEmailCode(code) }
    }

    /** Sensitive input is passed transiently to the gateway and never stored in UI state or logs. */
    fun submitVerificationCode(code: String) {
        if (!galleryGuard()) return
        if (code.isBlank()) {
            _state.update { it.copy(auth = it.auth.copy(error = "Enter the verification code.")) }
            return
        }
        runAuthCommand { gateway.submitVerificationCode(code) }
    }

    /** Sensitive input is passed transiently to the gateway and never stored in UI state or logs. */
    fun submitPassword(password: String) {
        if (!galleryGuard()) return
        if (password.isBlank()) {
            _state.update { it.copy(auth = it.auth.copy(error = "Enter the Telegram password.")) }
            return
        }
        runAuthCommand { gateway.submitPassword(password) }
    }

    fun cancelAuthorization() {
        if (!galleryGuard()) return
        runAuthCommand { gateway.cancelAuthorization() }
    }

    /**
     * Disconnects the local FCG session and applies the fail-closed logout lifecycle: the Backup
     * gate is locked, protected UI/in-memory state and caches are cleared, and the UI never claims
     * that remote backups were deleted. Local session deletion remains the gateway's contract and
     * happens even when remote logout cannot be confirmed.
     */
    fun logout() {
        if (!galleryGuard()) return
        if (_state.value.auth.submitting) return
        viewModelScope.launch {
            if (!isGalleryUnlocked()) return@launch
            _state.update { it.copy(auth = it.auth.copy(submitting = true, error = null)) }
            // Fail closed immediately: lock the gate and clear protected in-memory/UI state and
            // app-private caches before awaiting the gateway. The local session deletion happens
            // in the gateway even if remote logout cannot be confirmed.
            authController.lock()
            clearProtectedState()
            try {
                remoteMediaCache.clear()
            } catch (_: Exception) {
                // Cache clearing failure must not prevent local session teardown or lock/clear.
            }
            try {
                clearThumbnailCaches()
            } catch (_: Exception) {
                // Thumbnail cache clearing is best-effort; protected state is already locked/cleared.
            }
            val outcome: Result<GatewayResult<AuthStatus>> = try {
                Result.success(gateway.logout())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Result.failure(IllegalStateException("Logout failed"))
            }
            outcome.fold(
                onSuccess = { result ->
                    when (result) {
                        is GatewayResult.Success -> {
                            applyAuthStatus(result.value)
                            val unconfirmed = result.value.safeDetail
                                ?.contains("could not be confirmed", ignoreCase = true) == true
                            showMessage(
                                if (unconfirmed) {
                                    "Disconnected locally; remote logout could not be confirmed. Remote backups were not deleted."
                                } else {
                                    "Disconnected locally. Remote backups were not deleted."
                                },
                            )
                        }
                        is GatewayResult.Failure -> {
                            _state.update { it.copy(auth = lockedAuthState()) }
                            showMessage(
                                "Disconnected locally; remote logout could not be confirmed (${errorText(result.error)}). Remote backups were not deleted.",
                            )
                        }
                    }
                },
                onFailure = {
                    _state.update { it.copy(auth = lockedAuthState()) }
                    showMessage(
                        "Disconnected locally; remote logout could not be confirmed. Remote backups were not deleted.",
                    )
                },
            )
        }
    }

    private fun runAuthCommand(
        submittingState: Boolean = true,
        command: suspend () -> GatewayResult<AuthStatus>,
    ) {
        if (_state.value.auth.submitting) return
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation) || _state.value.auth.submitting) return@launchProtected
            _state.update {
                if (!it.gate.isUnlocked || generation != protectedGeneration) it
                else it.copy(auth = it.auth.copy(submitting = submittingState, error = null))
            }
            val result = command()
            if (!canPublish(generation)) return@launchProtected
            when (result) {
                is GatewayResult.Success -> applyAuthStatus(result.value, generation)
                is GatewayResult.Failure -> _state.update { current ->
                    when {
                        !current.gate.isUnlocked -> current.copy(auth = lockedAuthState())
                        generation != protectedGeneration -> current
                        else -> current.copy(
                            auth = current.auth.copy(submitting = false, error = errorText(result.error)),
                        )
                    }
                }
            }
        }
    }

    private fun applyAuthStatus(status: AuthStatus, expectedGeneration: Long? = null) {
        _state.update { current ->
            when {
                !current.gate.isUnlocked -> current.copy(auth = lockedAuthState())
                expectedGeneration != null && expectedGeneration != protectedGeneration -> current
                else -> current.copy(
                    auth = AuthUiState(
                        state = status.state,
                        accountRef = status.accountRef,
                        safeDetail = status.safeDetail,
                        unavailableReason = status.unavailableReason,
                        refreshing = false,
                        submitting = false,
                        error = null,
                    ),
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // T03 — Destinations
    // ---------------------------------------------------------------------------------------------

    fun refreshDestinations() {
        if (!galleryGuard()) return
        if (_state.value.destinationsRefreshing) return
        destinationsVersion++
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            destinationsVersion++
            _state.update {
                if (it.gate.isUnlocked) it.copy(destinationsRefreshing = true, destinationsError = null) else it
            }
            when (val result = destinationRepository.refreshFromGateway()) {
                is GatewayResult.Success -> {
                    if (!canPublish(generation)) return@launchProtected
                    destinationsVersion++
                    _state.update {
                        if (!it.gate.isUnlocked) it else it.copy(
                            destinations = result.value,
                            destinationsRefreshing = false,
                            destinationsError = null,
                        )
                    }
                    if (result.value.isEmpty()) {
                        showMessage("No eligible Telegram destinations were found.")
                    } else {
                        showMessage("Destinations refreshed. Select one to use for new backups.")
                    }
                }
                is GatewayResult.Failure -> {
                    if (!canPublish(generation)) return@launchProtected
                    destinationsVersion++
                    _state.update {
                        if (!it.gate.isUnlocked) it else it.copy(
                            destinationsRefreshing = false,
                            destinationsError = errorText(result.error),
                        )
                    }
                    if (result.error.category == ErrorCategory.AUTH_REQUIRED ||
                        result.error.category == ErrorCategory.SESSION_EXPIRED ||
                        result.error.category == ErrorCategory.SESSION_REVOKED
                    ) {
                        refreshAuthStatus()
                    }
                }
            }
        }
    }

    fun selectDestination(destinationId: DestinationId) {
        if (!galleryGuard()) return
        if (_state.value.selectingDestinationId != null) return
        destinationsVersion++
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            destinationsVersion++
            _state.update {
                if (it.gate.isUnlocked) it.copy(selectingDestinationId = destinationId.value) else it
            }
            val validation = try {
                destinationRepository.selectActiveDestination(destinationId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (canPublish(generation)) {
                    destinationsVersion++
                    _state.update {
                        if (it.gate.isUnlocked) it.copy(selectingDestinationId = null) else it
                    }
                    showMessage("The destination could not be verified.")
                }
                return@launchProtected
            }
            if (!canPublish(generation)) return@launchProtected
            val destinations = protectedQuery(emptyList<BackupDestination>()) { destinationRepository.getAll() }
            if (!canPublish(generation)) return@launchProtected
            destinationsVersion++
            _state.update {
                if (!it.gate.isUnlocked) it else it.copy(destinations = destinations, selectingDestinationId = null)
            }
            if (validation.selectable) {
                showMessage("Destination selected for new backups after verification.")
            } else {
                showMessage("Destination not selected: ${validation.reason ?: "verification failed"}")
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // T04 — Rules and automatic ingestion
    // ---------------------------------------------------------------------------------------------

    fun refreshRules() {
        if (!galleryGuard()) return
        rulesVersion++
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            rulesVersion++
            _state.update { if (it.gate.isUnlocked) it.copy(rulesLoading = true) else it }
            val rules = protectedQuery(emptyList<BackupRule>()) { ruleRepository.getRules() }
            if (!canPublish(generation)) return@launchProtected
            rulesVersion++
            _state.update {
                if (it.gate.isUnlocked) it.copy(rules = rules, rulesLoading = false) else it
            }
        }
    }

    fun saveRule(rule: BackupRule, userConfirmedEnable: Boolean) {
        if (!galleryGuard()) return
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val saved = try {
                ruleRepository.saveRule(rule, userConfirmedEnable = userConfirmedEnable)
            } catch (_: IllegalArgumentException) {
                if (canPublish(generation)) showMessage("Confirm enabling the rule before saving it.")
                return@launchProtected
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (canPublish(generation)) showMessage("The backup rule could not be saved.")
                return@launchProtected
            }
            if (!canPublish(generation)) return@launchProtected
            val rules = protectedQuery(emptyList<BackupRule>()) { ruleRepository.getRules() }
            if (!canPublish(generation)) return@launchProtected
            rulesVersion++
            _state.update { if (it.gate.isUnlocked) it.copy(rules = rules) else it }
            if (saved.enabled && saved.includeExistingMedia && userConfirmedEnable) {
                ingestExistingMedia(trigger = "the confirmed rule", generation = generation)
            } else {
                showMessage(if (saved.enabled) "Rule saved and enabled." else "Rule saved. Automatic backup is off for this rule.")
            }
        }
    }

    fun setRuleEnabled(ruleId: BackupRuleId, enabled: Boolean, userConfirmed: Boolean) {
        if (!galleryGuard()) return
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val updated = try {
                ruleRepository.setEnabled(ruleId, enabled, userConfirmed)
            } catch (_: IllegalArgumentException) {
                if (canPublish(generation)) showMessage("Enabling this rule requires explicit confirmation.")
                return@launchProtected
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (canPublish(generation)) showMessage("The backup rule could not be updated.")
                return@launchProtected
            }
            if (!canPublish(generation)) return@launchProtected
            if (updated == null) {
                showMessage("The backup rule was not found.")
                return@launchProtected
            }
            val rules = protectedQuery(emptyList<BackupRule>()) { ruleRepository.getRules() }
            if (!canPublish(generation)) return@launchProtected
            rulesVersion++
            _state.update { if (it.gate.isUnlocked) it.copy(rules = rules) else it }
            if (enabled && updated.includeExistingMedia && userConfirmed) {
                ingestExistingMedia(trigger = "the confirmed rule", generation = generation)
            } else {
                showMessage(if (enabled) "Rule enabled." else "Rule disabled.")
            }
        }
    }

    fun deleteRule(ruleId: BackupRuleId) {
        if (!galleryGuard()) return
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val deleted = ruleRepository.deleteRule(ruleId)
            if (!canPublish(generation)) return@launchProtected
            val rules = protectedQuery(emptyList<BackupRule>()) { ruleRepository.getRules() }
            if (!canPublish(generation)) return@launchProtected
            rulesVersion++
            _state.update { if (it.gate.isUnlocked) it.copy(rules = rules) else it }
            showMessage(if (deleted) "Rule deleted." else "The backup rule was not found.")
        }
    }

    /** Explicit opt-in pass over existing media for rules that opted into existing media. */
    fun runExistingMediaOptIn() {
        if (!galleryGuard()) return
        val generation = protectedGeneration
        launchProtected { ingestExistingMedia(trigger = "existing media", generation = generation) }
    }

    private suspend fun ingestExistingMedia(trigger: String, generation: Long) {
        if (!canPublish(generation)) return
        val outcome = try {
            withContext(ioDispatcher) { autoBackupIngestionService.ingestExistingOptIn() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (canPublish(generation)) showMessage("Automatic backup could not evaluate $trigger.")
            return
        }
        if (!canPublish(generation)) return
        if (outcome.enqueued > 0) schedulerKick()
        showMessage(formatIngestionMessage(outcome))
    }

    private fun formatIngestionMessage(outcome: com.fcg.core.data.AutoBackupIngestionOutcome): String {
        if (!outcome.evaluationRun) {
            return if (outcome.enabledRuleCount == 0) {
                "No enabled confirmed rule. Automatic backup is off."
            } else {
                "Automatic backup is waiting: no active verified destination is available."
            }
        }
        val parts = ArrayList<String>()
        if (outcome.enqueued > 0) parts += "queued ${outcome.enqueued}"
        if (outcome.alreadyQueued > 0) parts += "${outcome.alreadyQueued} already queued"
        if (outcome.alreadyBackedUp > 0) parts += "${outcome.alreadyBackedUp} already backed up"
        if (outcome.skipped > 0) parts += "${outcome.skipped} skipped by rule"
        if (outcome.failed > 0) parts += "${outcome.failed} could not be queued"
        return if (parts.isEmpty()) {
            "No items matched the confirmed automatic backup rules."
        } else {
            "Automatic backup: ${parts.joinToString(", ")}."
        }
    }

    // ---------------------------------------------------------------------------------------------
    // T05 — Manual backup preflight and queueing
    // ---------------------------------------------------------------------------------------------

    fun prepareManualBackup(localIds: Set<LocalMediaId>) {
        if (!galleryGuard()) return
        if (localIds.isEmpty()) {
            showMessage("Select local items to back up.")
            return
        }
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val items = protectedQuery(emptyList<LocalMediaItem>()) {
                localIds.mapNotNull { id -> localMediaRepository.getById(id) }
            }
            val destination = protectedQuery<BackupDestination?>(null) { destinationRepository.getActive() }
            if (!canPublish(generation)) return@launchProtected
            val destinationProblem = when {
                destination == null -> "No active backup destination. Connect Telegram and select a destination first."
                !destination.canAcceptNewWork ->
                    "The active destination is not currently verified for new backups. Refresh destinations and verify it again."
                else -> null
            }
            val planned = items.map { item ->
                val preflight = if (destination == null) {
                    PreflightOutcome.Blocked(
                        ErrorCategory.DESTINATION_UNAVAILABLE,
                        destinationProblem ?: "No active destination",
                    )
                } else {
                    UploadPreflight.evaluate(item, destination)
                }
                ManualBackupItemUi(item = item, preflight = preflight)
            }
            if (planned.isEmpty()) {
                showMessage("The selected local items are no longer in the catalogue.")
                return@launchProtected
            }
            _state.update {
                if (!it.gate.isUnlocked || generation != protectedGeneration) it else it.copy(
                    manualBackup = ManualBackupUiState(
                        items = planned,
                        destination = destination,
                        destinationProblem = destinationProblem,
                    ),
                )
            }
        }
    }

    fun updateManualBackupPolicy(networkPolicy: NetworkPolicy, chargingOnly: Boolean) {
        if (!galleryGuard()) return
        _state.update { current ->
            if (!current.gate.isUnlocked) return@update current
            val plan = current.manualBackup ?: return@update current
            if (plan.queueing || plan.finished) return@update current
            current.copy(manualBackup = plan.copy(networkPolicy = networkPolicy, chargingOnly = chargingOnly))
        }
    }

    fun confirmManualBackup() {
        if (!galleryGuard()) return
        val initialPlan = _state.value.manualBackup ?: return
        if (initialPlan.queueing || initialPlan.finished) return
        val initialDestination = initialPlan.destination
        if (initialDestination == null || !initialDestination.canAcceptNewWork) {
            showMessage(initialPlan.destinationProblem ?: "No active verified destination is available.")
            return
        }
        manualConfirmJob?.cancel()
        val generation = protectedGeneration
        manualConfirmJob = launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val plan = _state.value.manualBackup ?: return@launchProtected
            if (plan.queueing || plan.finished) return@launchProtected
            val destination = plan.destination
            if (destination == null || !destination.canAcceptNewWork) {
                showMessage(plan.destinationProblem ?: "No active verified destination is available.")
                return@launchProtected
            }
            _state.update { current ->
                if (!current.gate.isUnlocked || generation != protectedGeneration) return@update current
                val currentPlan = current.manualBackup ?: return@update current
                if (currentPlan.queueing || currentPlan.finished) return@update current
                current.copy(manualBackup = currentPlan.copy(queueing = true))
            }
            val updatedItems = ArrayList<ManualBackupItemUi>()
            var queued = 0
            var already = 0
            var rejected = 0
            for (entry in plan.items) {
                if (!canPublish(generation)) return@launchProtected
                val activePlan = _state.value.manualBackup ?: return@launchProtected
                // Revalidate the live plan before each irreversible enqueue step.
                if (!activePlan.queueing ||
                    activePlan.finished ||
                    activePlan.destination?.id != destination.id ||
                    activePlan.networkPolicy != plan.networkPolicy ||
                    activePlan.chargingOnly != plan.chargingOnly ||
                    activePlan.items.map { it.item.id } != plan.items.map { it.item.id }
                ) {
                    return@launchProtected
                }
                if (entry.preflight !is PreflightOutcome.Ready || entry.result != null) {
                    updatedItems += entry
                    continue
                }
                if (!canPublish(generation)) return@launchProtected
                val result = try {
                    backupCoordinator.queueManualUpload(
                        localMediaId = entry.item.id,
                        destinationId = destination.id,
                        networkPolicy = activePlan.networkPolicy,
                        chargingOnly = activePlan.chargingOnly,
                        explicitNewVersionNonce = null,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    UploadEnqueueResult.Rejected(
                        ErrorCategory.UNKNOWN_REDACTED,
                        "The item could not be queued",
                    )
                }
                if (!canPublish(generation)) return@launchProtected
                when (result) {
                    is UploadEnqueueResult.Enqueued -> {
                        queued++
                        updatedItems += entry.copy(result = "Queued for backup")
                    }
                    is UploadEnqueueResult.AlreadyBackedUp -> {
                        already++
                        updatedItems += entry.copy(result = "Already backed up")
                    }
                    is UploadEnqueueResult.Rejected -> {
                        rejected++
                        val category = result.category
                        val text = when {
                            category != null -> "Not queued: ${category.userMessage} (${Redactor.redact(result.detail)})"
                            else -> "Not queued: ${Redactor.redact(result.detail)}"
                        }
                        updatedItems += entry.copy(result = text, resultCategory = category)
                    }
                }
                _state.update { current ->
                    if (!current.gate.isUnlocked || generation != protectedGeneration) return@update current
                    val currentPlan = current.manualBackup ?: return@update current
                    current.copy(manualBackup = currentPlan.copy(items = updatedItems.toList()))
                }
            }
            if (!canPublish(generation)) return@launchProtected
            if (queued > 0) schedulerKick()
            val summary = buildString {
                append("Queued $queued item(s) for backup.")
                if (already > 0) append(" $already already backed up.")
                if (rejected > 0) append(" $rejected not queued.")
                append(" Originals are uploaded unchanged; nothing is compressed or split.")
            }
            _state.update { current ->
                if (!current.gate.isUnlocked || generation != protectedGeneration) return@update current
                val currentPlan = current.manualBackup ?: return@update current
                current.copy(
                    manualBackup = currentPlan.copy(
                        items = updatedItems,
                        queueing = false,
                        finished = true,
                        summary = summary,
                    ),
                )
            }
            showMessage(summary)
        }
    }

    fun dismissManualBackup() {
        if (!galleryGuard()) return
        val plan = _state.value.manualBackup ?: return
        if (plan.queueing) return
        _state.update { current ->
            if (!current.gate.isUnlocked) current else current.copy(manualBackup = null)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // T06 — Queue controls and truthful progress
    // ---------------------------------------------------------------------------------------------

    private suspend fun refreshQueueView(generation: Long, rawVersion: Long) {
        if (!canPublish(generation)) return
        val work = rawWork
        val locals = protectedQuery(emptyList<LocalMediaItem>()) { localMediaRepository.getAll() }
        if (!canPublish(generation)) return
        val remote = protectedQuery(emptyList<RemoteBackupRecord>()) { remoteBackupRepository.getAll() }
        if (!canPublish(generation)) return
        if (rawVersion != queueRawVersion) return
        val names = locals.associate { it.id to it.displayName }
        val ui = work.map { item ->
            WorkUiMapping.toUi(
                item = item,
                localName = item.localMediaId?.let { names[it] },
                remoteName = item.remoteBackupId
                    ?.let { id -> remote.firstOrNull { it.id == id }?.originalDisplayName },
            )
        }.sortedByDescending { it.item.updatedAtMillis }
        localNames = names
        allRecordsVersion++
        allRecords = remote
        queueViewVersion++
        _state.update {
            if (!it.gate.isUnlocked || generation != protectedGeneration) it else it.copy(workItems = ui)
        }
    }

    fun refreshQueueState() {
        if (!galleryGuard()) return
        queueControlVersion++
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val paused = try {
                withContext(ioDispatcher) { queueRepository.isPaused() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (!canPublish(generation)) return@launchProtected
            queueControlVersion++
            _state.update {
                if (!it.gate.isUnlocked) it else it.copy(queuePaused = paused)
            }
        }
    }

    fun pauseQueue() {
        if (!galleryGuard()) return
        if (_state.value.queueBusy) return
        queueControlVersion++
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            queueControlVersion++
            _state.update { if (it.gate.isUnlocked) it.copy(queueBusy = true) else it }
            val paused = try {
                queueRepository.pauseAll()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (canPublish(generation)) {
                    queueControlVersion++
                    _state.update { if (it.gate.isUnlocked) it.copy(queueBusy = false) else it }
                    showMessage("The queue could not be paused.")
                }
                return@launchProtected
            }
            if (!canPublish(generation)) return@launchProtected
            val isPaused = try {
                withContext(ioDispatcher) { queueRepository.isPaused() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                true
            }
            if (!canPublish(generation)) return@launchProtected
            queueControlVersion++
            _state.update {
                if (!it.gate.isUnlocked) it else it.copy(queuePaused = isPaused, queueBusy = false)
            }
            showMessage(
                "Queue paused. $paused waiting item(s) moved to Paused. Items already transferring finish their current step; no new item starts.",
            )
        }
    }

    fun resumeQueue() {
        if (!galleryGuard()) return
        if (_state.value.queueBusy) return
        queueControlVersion++
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            queueControlVersion++
            _state.update { if (it.gate.isUnlocked) it.copy(queueBusy = true) else it }
            val resumed = try {
                queueRepository.resumeAll()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (canPublish(generation)) {
                    queueControlVersion++
                    _state.update { if (it.gate.isUnlocked) it.copy(queueBusy = false) else it }
                    showMessage("The queue could not be resumed.")
                }
                return@launchProtected
            }
            if (!canPublish(generation)) return@launchProtected
            val isPaused = try {
                withContext(ioDispatcher) { queueRepository.isPaused() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (!canPublish(generation)) return@launchProtected
            queueControlVersion++
            _state.update {
                if (!it.gate.isUnlocked) it else it.copy(queuePaused = isPaused, queueBusy = false)
            }
            if (!isPaused) schedulerKick()
            showMessage("Queue resumed. $resumed paused item(s) returned to the queue.")
        }
    }

    fun retryWork(id: WorkItemId) {
        if (!galleryGuard()) return
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val result = try {
                queueRepository.retry(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!canPublish(generation)) return@launchProtected
            when (result) {
                is WorkControlResult.Updated -> {
                    schedulerKick()
                    showMessage("Item returned to the queue for retry.")
                }
                is WorkControlResult.NotAllowed -> showMessage("Retry not allowed: ${result.reason}")
                is WorkControlResult.NotFound -> showMessage("The work item was not found.")
                null -> showMessage("The work item could not be retried.")
            }
        }
    }

    fun cancelWork(id: WorkItemId) {
        if (!galleryGuard()) return
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val result = try {
                queueRepository.cancel(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!canPublish(generation)) return@launchProtected
            when (result) {
                is WorkControlResult.Updated -> {
                    schedulerKick()
                    showMessage("Work item cancelled. It will not be retried.")
                }
                is WorkControlResult.NotAllowed -> showMessage("Cancellation not allowed: ${result.reason}")
                is WorkControlResult.NotFound -> showMessage("The work item was not found.")
                null -> showMessage("The work item could not be cancelled.")
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // T01 / T07 — Protected Backup Gallery
    // ---------------------------------------------------------------------------------------------

    fun unlockBackupGallery() {
        if (authController.state.value.authenticating) return
        viewModelScope.launch {
            try {
                authController.unlock()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The controller has failed closed; syncGateState below publishes its locked state.
            }
            // Publish the final gate state/message for every outcome (unlocked, cancelled, failed,
            // locked out or provider unavailable) and restore protected state only when unlocked.
            syncGateState(authController.state.value)
        }
    }

    fun lockBackupGallery() {
        authController.lock()
        clearProtectedState()
    }

    fun markGalleryUserActivity() {
        if (isGalleryUnlocked()) authController.markUserActivity()
    }

    private fun isGalleryUnlocked(): Boolean {
        authController.refresh()
        return authController.state.value.isUnlocked
    }

    private fun galleryGuard(): Boolean {
        if (isGalleryUnlocked()) return true
        clearProtectedState()
        showMessage("Backup Gallery is locked. Unlock with your device screen lock first.")
        return false
    }

    private fun canPublish(generation: Long): Boolean {
        if (generation != protectedGeneration) return false
        if (isGalleryUnlocked()) return true
        clearProtectedState()
        return false
    }

    private fun launchProtected(block: suspend () -> Unit): Job {
        val job = viewModelScope.launch { block() }
        synchronized(protectedJobs) { protectedJobs += job }
        job.invokeOnCompletion {
            synchronized(protectedJobs) { protectedJobs -= job }
        }
        return job
    }

    private suspend fun <T> protectedQuery(fallback: T, query: suspend () -> T): T =
        try {
            withContext(ioDispatcher) { query() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            fallback
        }

    private fun syncGateState(auth: BackupAuthUiState) {
        val wasUnlocked = lastGalleryUnlocked
        if (auth.isUnlocked) {
            lastGalleryUnlocked = true
            _state.update { it.copy(gate = auth) }
            if (!wasUnlocked) restoreProtectedState()
        } else if (wasUnlocked || _state.value.gate.isUnlocked) {
            clearProtectedState()
        } else {
            _state.update { it.copy(gate = auth, auth = lockedAuthState()) }
        }
    }

    private fun lockedAuthState(): AuthUiState = AuthUiState()

    private fun scrubLockedAuthState() {
        _state.update { current ->
            if (current.gate.isUnlocked) current else current.copy(auth = lockedAuthState())
        }
    }

    private fun clearedState(current: BackupUiState): BackupUiState = current.copy(
        auth = lockedAuthState(),
        destinations = emptyList(),
        destinationsRefreshing = false,
        destinationsError = null,
        selectingDestinationId = null,
        rules = emptyList(),
        rulesLoading = false,
        folders = emptyList(),
        workItems = emptyList(),
        queuePaused = false,
        queueBusy = false,
        confirmedBackups = emptyList(),
        backupGalleryLoading = false,
        backupGalleryLoadedOnce = false,
        backupQuery = BackupGalleryQuery(),
        backupSelectionMode = false,
        selectedBackupIds = emptySet(),
        backupDetailsId = null,
        cacheStates = emptyMap(),
        cacheUsage = CacheUsage(
            totalBytes = 0L,
            maxBytes = RemoteMediaCache.DEFAULT_MAX_CACHE_BYTES,
            entryCount = 0,
        ),
        remoteViewer = null,
        restorePlan = null,
        restoreOutcomes = emptyMap(),
        recovery = RecoveryUiState(),
        manualBackup = null,
        message = null,
    )

    private fun cancelProtectedWork() {
        val jobs = synchronized(protectedJobs) { protectedJobs.toList() }
        jobs.forEach { it.cancel() }
        synchronized(protectedJobs) { protectedJobs.clear() }
        viewerFetchJob = null
        manualConfirmJob = null
        restoreConfirmJob = null
        restoreJob = null
        authRefreshJob = null
    }

    private fun clearProtectedState() {
        protectedGeneration++
        lastGalleryUnlocked = false
        cancelProtectedWork()
        confirmedRecords = emptyList()
        allRecords = emptyList()
        localNames = emptyMap()
        rawWork = emptyList()
        _state.update { current -> clearedState(current).copy(gate = authController.state.value) }
    }

    private fun restoreProtectedState() {
        if (!isGalleryUnlocked()) return
        refreshAuthStatus()
        val generation = protectedGeneration
        restoreJob?.cancel()
        restoreJob = launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val destinationsVersionAtStart = destinationsVersion
            val rulesVersionAtStart = rulesVersion
            val foldersVersionAtStart = foldersVersion
            val queueControlAtStart = queueControlVersion
            val queueViewAtStart = queueViewVersion
            val queueRawAtStart = queueRawVersion
            val galleryVersionAtStart = galleryVersion
            val allRecordsVersionAtStart = allRecordsVersion
            val recoveryVersionAtStart = recoveryVersion
            val cacheVersionAtStart = cacheVersion

            val destinations = protectedQuery(emptyList<BackupDestination>()) { destinationRepository.getAll() }
            val rules = protectedQuery(emptyList<BackupRule>()) { ruleRepository.getRules() }
            val folders = protectedQuery(emptyList<LocalFolderSummary>()) { localMediaRepository.folderSummaries() }
            val work = protectedQuery(emptyList<com.fcg.core.model.WorkItem>()) { queueRepository.getAll() }
            val paused = try {
                withContext(ioDispatcher) { queueRepository.isPaused() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            val localItems = protectedQuery(emptyList<LocalMediaItem>()) { localMediaRepository.getAll() }
            val remoteAll = protectedQuery(emptyList<RemoteBackupRecord>()) { remoteBackupRepository.getAll() }
            val scans = protectedQuery(emptyList<ArchiveScanRecord>()) { archiveScanRepository.getAll() }
            val cacheStates = remoteMediaCache.state.value
            val cacheUsage = remoteMediaCache.usage()
            if (!canPublish(generation)) return@launchProtected

            val names = localItems.associate { it.id to it.displayName }
            val localIds = localItems.mapTo(HashSet()) { it.id }
            val confirmed = remoteAll.filter { it.status == RemoteBackupStatus.CONFIRMED }
            val galleryItems = confirmed.map { record ->
                BackupGalleryQuerying.itemFor(
                    record = record,
                    localCopyInCatalogue = record.localMediaId?.let { it in localIds } == true,
                )
            }
            val workItems = work.map { item ->
                WorkUiMapping.toUi(
                    item = item,
                    localName = item.localMediaId?.let { names[it] },
                    remoteName = item.remoteBackupId
                        ?.let { id -> remoteAll.firstOrNull { it.id == id }?.originalDisplayName },
                )
            }.sortedByDescending { it.item.updatedAtMillis }

            val destinationsUnchanged = destinationsVersionAtStart == destinationsVersion
            if (destinationsUnchanged) {
                destinationsVersion++
                _state.update { current ->
                    if (!current.gate.isUnlocked || generation != protectedGeneration) current else current.copy(
                        destinations = destinations,
                        destinationsRefreshing = false,
                        destinationsError = null,
                        selectingDestinationId = null,
                    )
                }
            }
            val rulesUnchanged = rulesVersionAtStart == rulesVersion
            if (rulesUnchanged) {
                rulesVersion++
                _state.update { current ->
                    if (!current.gate.isUnlocked || generation != protectedGeneration) current
                    else current.copy(rules = rules, rulesLoading = false)
                }
            }
            val foldersUnchanged = foldersVersionAtStart == foldersVersion
            if (foldersUnchanged) {
                foldersVersion++
                _state.update { current ->
                    if (!current.gate.isUnlocked || generation != protectedGeneration) current
                    else current.copy(folders = folders)
                }
            }
            val controlUnchanged = queueControlAtStart == queueControlVersion
            val viewUnchanged = queueViewAtStart == queueViewVersion && queueRawAtStart == queueRawVersion
            if (controlUnchanged) queueControlVersion++
            if (viewUnchanged) {
                queueViewVersion++
                rawWork = work
                localNames = names
            }
            if (controlUnchanged || viewUnchanged) {
                _state.update { current ->
                    if (!current.gate.isUnlocked || generation != protectedGeneration) current else current.copy(
                        workItems = if (viewUnchanged) workItems else current.workItems,
                        queuePaused = if (controlUnchanged) paused else current.queuePaused,
                        queueBusy = if (controlUnchanged) false else current.queueBusy,
                    )
                }
            }
            if (galleryVersionAtStart == galleryVersion) {
                galleryVersion++
                confirmedRecords = confirmed
                _state.update { current ->
                    if (!current.gate.isUnlocked || generation != protectedGeneration) current else current.copy(
                        confirmedBackups = galleryItems,
                        backupGalleryLoading = false,
                        backupGalleryLoadedOnce = true,
                    )
                }
            }
            if (allRecordsVersionAtStart == allRecordsVersion) {
                allRecordsVersion++
                allRecords = remoteAll
            }
            if (recoveryVersionAtStart == recoveryVersion) {
                recoveryVersion++
                _state.update { current ->
                    if (!current.gate.isUnlocked || generation != protectedGeneration) current else current.copy(
                        recovery = RecoveryUiState(
                            scanRecords = scans.sortedByDescending { scan -> scan.startedAtMillis },
                            unavailable = remoteAll.filter { record -> record.status == RemoteBackupStatus.REMOTE_UNAVAILABLE },
                            deletedRemote = remoteAll.filter { record -> record.status == RemoteBackupStatus.DELETED_REMOTE },
                            loading = false,
                            busy = false,
                            error = null,
                        ),
                    )
                }
            }
            if (cacheVersionAtStart == cacheVersion) {
                cacheVersion++
                _state.update { current ->
                    if (!current.gate.isUnlocked || generation != protectedGeneration) current else current.copy(
                        cacheStates = cacheStates,
                        cacheUsage = cacheUsage,
                    )
                }
            }
        }
    }

    private suspend fun publishGallery(localIds: Set<LocalMediaId>? = null, generation: Long = protectedGeneration) {
        if (!canPublish(generation)) return
        val resolvedLocalIds = localIds ?: protectedQuery(emptySet<LocalMediaId>()) {
            localMediaRepository.getAll().mapTo(HashSet()) { it.id }
        }
        if (!canPublish(generation)) return
        val records = confirmedRecords
        val items = records
            .filter { it.status == RemoteBackupStatus.CONFIRMED }
            .map { record ->
                BackupGalleryQuerying.itemFor(
                    record = record,
                    localCopyInCatalogue = record.localMediaId?.let { it in resolvedLocalIds } == true,
                )
            }
        galleryVersion++
        _state.update { current ->
            if (!current.gate.isUnlocked || generation != protectedGeneration) current else current.copy(
                confirmedBackups = items,
                backupGalleryLoading = false,
                backupGalleryLoadedOnce = true,
            )
        }
    }

    fun refreshBackupGallery() {
        if (!galleryGuard()) return
        galleryVersion++
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            galleryVersion++
            _state.update { if (it.gate.isUnlocked) it.copy(backupGalleryLoading = true) else it }
            val localIds = protectedQuery(emptySet<LocalMediaId>()) {
                localMediaRepository.getAll().mapTo(HashSet()) { it.id }
            }
            if (!canPublish(generation)) return@launchProtected
            publishGallery(localIds, generation)
        }
    }

    fun setBackupSearch(text: String) {
        if (!isGalleryUnlocked()) return
        authController.markUserActivity()
        _state.update { if (it.gate.isUnlocked) it.copy(backupQuery = it.backupQuery.copy(search = text.take(200))) else it }
    }

    fun setBackupCategory(filter: BackupCategoryFilter) {
        if (!isGalleryUnlocked()) return
        authController.markUserActivity()
        _state.update { if (it.gate.isUnlocked) it.copy(backupQuery = it.backupQuery.copy(category = filter)) else it }
    }

    fun setBackupDateFilter(filter: BackupDateFilter) {
        if (!isGalleryUnlocked()) return
        authController.markUserActivity()
        _state.update { if (it.gate.isUnlocked) it.copy(backupQuery = it.backupQuery.copy(dateFilter = filter)) else it }
    }

    fun setBackupSort(sort: BackupSort) {
        if (!isGalleryUnlocked()) return
        authController.markUserActivity()
        _state.update { if (it.gate.isUnlocked) it.copy(backupQuery = it.backupQuery.copy(sort = sort)) else it }
    }

    fun clearBackupFilters() {
        if (!isGalleryUnlocked()) return
        authController.markUserActivity()
        _state.update {
            if (!it.gate.isUnlocked) it else it.copy(backupQuery = BackupGalleryQuery(sort = it.backupQuery.sort))
        }
    }

    fun openBackupDetails(id: RemoteBackupId) {
        if (!galleryGuard()) return
        if (_state.value.confirmedBackups.none { it.record.id == id }) return
        authController.markUserActivity()
        _state.update { if (it.gate.isUnlocked) it.copy(backupDetailsId = id) else it }
    }

    fun closeBackupDetails() {
        _state.update { current -> if (!current.gate.isUnlocked) current else current.copy(backupDetailsId = null) }
    }

    fun setBackupSelectionMode(enabled: Boolean) {
        if (!galleryGuard()) return
        authController.markUserActivity()
        _state.update {
            if (!it.gate.isUnlocked) it else it.copy(
                backupSelectionMode = enabled,
                selectedBackupIds = if (enabled) it.selectedBackupIds else emptySet(),
            )
        }
    }

    fun toggleBackupSelected(id: RemoteBackupId) {
        if (!galleryGuard()) return
        if (_state.value.confirmedBackups.none { it.record.id == id }) return
        authController.markUserActivity()
        _state.update { current ->
            if (!current.gate.isUnlocked) return@update current
            val next = if (id in current.selectedBackupIds) {
                current.selectedBackupIds - id
            } else {
                current.selectedBackupIds + id
            }
            current.copy(selectedBackupIds = next, backupSelectionMode = next.isNotEmpty())
        }
    }

    fun clearBackupSelection() {
        _state.update { current ->
            if (!current.gate.isUnlocked) current else current.copy(
                backupSelectionMode = false,
                selectedBackupIds = emptySet(),
                backupDetailsId = if (current.backupSelectionMode) null else current.backupDetailsId,
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // T08 — Remote-only viewer and bounded app-private cache
    // ---------------------------------------------------------------------------------------------

    fun openRemoteViewer(id: RemoteBackupId) {
        if (!galleryGuard()) return
        val record = confirmedRecords.firstOrNull { it.id == id && it.status == RemoteBackupStatus.CONFIRMED }
            ?: return
        authController.markUserActivity()
        _state.update {
            if (!it.gate.isUnlocked) it else it.copy(
                backupDetailsId = null,
                remoteViewer = RemoteViewerState(backupId = id, record = record),
            )
        }
    }

    fun closeRemoteViewer() {
        if (!isGalleryUnlocked()) return
        val viewerId = _state.value.remoteViewer?.backupId
        viewerFetchJob?.cancel()
        viewerFetchJob = null
        if (viewerId != null) {
            // Leaving the viewer cancels an unfinished on-demand fetch; cached files stay cached.
            if (_state.value.cacheStates[viewerId] is CacheEntryState.Downloading) {
                remoteMediaCache.cancel(viewerId)
            }
        }
        cacheVersion++
        _state.update {
            if (!it.gate.isUnlocked) it else it.copy(remoteViewer = null, cacheUsage = remoteMediaCache.usage())
        }
    }

    fun requestRemoteViewerFetch() {
        if (!galleryGuard()) return
        val viewer = _state.value.remoteViewer ?: return
        if (_state.value.cacheStates[viewer.backupId] is CacheEntryState.Downloading) return
        val record = confirmedRecords.firstOrNull {
            it.id == viewer.backupId && it.status == RemoteBackupStatus.CONFIRMED
        } ?: return
        val generation = protectedGeneration
        authController.markUserActivity()
        _state.update {
            if (!it.gate.isUnlocked) it else it.copy(remoteViewer = viewer.copy(explicitFetchRequested = true))
        }
        viewerFetchJob?.cancel()
        viewerFetchJob = launchProtected {
            try {
                if (!canPublish(generation)) return@launchProtected
                when (val result = remoteMediaCache.fetch(record)) {
                    is CacheFetchResult.Ready -> Unit
                    is CacheFetchResult.Failed -> if (canPublish(generation)) {
                        showMessage("Remote item could not be downloaded: ${result.category.userMessage}")
                    }
                    CacheFetchResult.Cancelled -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (canPublish(generation)) showMessage("Remote item could not be downloaded.")
            } finally {
                if (isGalleryUnlocked() && generation == protectedGeneration) {
                    val usage = remoteMediaCache.usage()
                    cacheVersion++
                    _state.update { if (it.gate.isUnlocked) it.copy(cacheUsage = usage) else it }
                }
            }
        }
    }

    fun cancelRemoteViewerFetch() {
        if (!isGalleryUnlocked()) return
        val viewer = _state.value.remoteViewer ?: return
        remoteMediaCache.cancel(viewer.backupId)
        cacheVersion++
        _state.update {
            if (!it.gate.isUnlocked) it else it.copy(cacheUsage = remoteMediaCache.usage())
        }
    }

    fun evictCachedBackup(id: RemoteBackupId) {
        if (!galleryGuard()) return
        remoteMediaCache.evict(id)
        cacheVersion++
        _state.update {
            if (!it.gate.isUnlocked) it else it.copy(cacheUsage = remoteMediaCache.usage())
        }
        showMessage("Removed this item from the app cache. Remote backups and restored files are unchanged.")
    }

    /** Clears only app-private cached downloads. Never deletes remote backups or MediaStore restores. */
    fun clearRemoteCache() {
        if (!galleryGuard()) return
        val result = remoteMediaCache.clear()
        cacheVersion++
        _state.update {
            if (!it.gate.isUnlocked) it else it.copy(cacheUsage = remoteMediaCache.usage())
        }
        showMessage(
            "Cleared ${result.entriesRemoved} cached item(s). Remote backups, local media and restored files are unchanged.",
        )
    }

    fun refreshCacheUsage() {
        if (!isGalleryUnlocked()) return
        cacheVersion++
        _state.update {
            if (!it.gate.isUnlocked) it else it.copy(cacheUsage = remoteMediaCache.usage())
        }
    }

    // ---------------------------------------------------------------------------------------------
    // T09 — Restore planning, duplicate nonce and batch queueing
    // ---------------------------------------------------------------------------------------------

    fun prepareRestorePlan(backupIds: List<RemoteBackupId>) {
        if (!galleryGuard()) return
        val ids = backupIds.distinct().filter { id ->
            confirmedRecords.any { it.id == id && it.status == RemoteBackupStatus.CONFIRMED }
        }
        if (ids.isEmpty()) {
            showMessage("Only confirmed backups can be restored.")
            return
        }
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val records = ids.mapNotNull { id -> confirmedRecords.firstOrNull { it.id == id } }
            if (records.isEmpty()) return@launchProtected
            val storage = protectedQuery<Long?>(null) { localContentAccess.availableStorageBytes() }
            if (!canPublish(generation)) return@launchProtected
            val defaultOption = if (canUseTargetOption(records, RestoreTargetOption.GALLERY_LOCATION)) {
                RestoreTargetOption.GALLERY_LOCATION
            } else {
                RestoreTargetOption.DOWNLOADS
            }
            val base = RestorePlanUi(
                backupIds = ids,
                records = records,
                targetOption = defaultOption,
            )
            val evaluated = evaluateRestorePlan(base, storage, generation)
            if (!canPublish(generation)) return@launchProtected
            _state.update { current ->
                if (!current.gate.isUnlocked || generation != protectedGeneration) {
                    current
                } else {
                    current.copy(restorePlan = evaluated, restoreOutcomes = emptyMap())
                }
            }
        }
    }

    private suspend fun evaluateRestorePlan(
        plan: RestorePlanUi,
        storage: Long?,
        generation: Long,
    ): RestorePlanUi {
        if (!canPublish(generation)) return plan
        val destinations = protectedQuery(emptyList<BackupDestination>()) { destinationRepository.getAll() }
        if (!canPublish(generation)) return plan
        val duplicateIds = LinkedHashSet<RemoteBackupId>()
        val preflight = LinkedHashMap<RemoteBackupId, PreflightOutcome>()
        for (record in plan.records) {
            if (!canPublish(generation)) return plan
            val target = plan.targetLocationRef(record)
            val alreadyRestored = protectedQuery(false) {
                restoreHistoryRepository.hasCompletedRestore(record.id, target)
            }
            if (!canPublish(generation)) return plan
            if (alreadyRestored) duplicateIds += record.id
            val destination = destinations.firstOrNull { it.id == record.destinationId }
            preflight[record.id] = if (destination == null) {
                PreflightOutcome.Blocked(
                    ErrorCategory.DESTINATION_UNAVAILABLE,
                    "The destination for this backup is no longer stored",
                )
            } else {
                RestorePreflight.evaluate(
                    RestorePreflightInput(
                        remote = record,
                        destination = destination,
                        availableStorageBytes = storage,
                        existingLocalCopyForSameTarget = alreadyRestored,
                        explicitDuplicateRequested = plan.explicitDuplicateRequested,
                    ),
                )
            }
        }
        return plan.copy(
            duplicateRiskIds = duplicateIds,
            preflightByBackup = preflight,
        )
    }

    fun updateRestoreTargetOption(option: RestoreTargetOption) {
        if (!galleryGuard()) return
        val plan = _state.value.restorePlan ?: return
        if (plan.enqueuing) return
        if (!canUseTargetOption(plan.records, option)) {
            showMessage("Files other than photos and videos restore only to Downloads. Choose Downloads for this plan.")
            return
        }
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val currentPlan = _state.value.restorePlan ?: return@launchProtected
            if (currentPlan.enqueuing) return@launchProtected
            if (!canUseTargetOption(currentPlan.records, option)) {
                showMessage("Files other than photos and videos restore only to Downloads. Choose Downloads for this plan.")
                return@launchProtected
            }
            val storage = protectedQuery<Long?>(null) { localContentAccess.availableStorageBytes() }
            if (!canPublish(generation)) return@launchProtected
            val evaluated = evaluateRestorePlan(currentPlan.copy(targetOption = option), storage, generation)
            if (!canPublish(generation)) return@launchProtected
            _state.update { current ->
                if (!current.gate.isUnlocked || generation != protectedGeneration) return@update current
                val activePlan = current.restorePlan ?: return@update current
                if (activePlan.enqueuing || activePlan.backupIds != evaluated.backupIds) return@update current
                current.copy(restorePlan = evaluated)
            }
        }
    }

    fun updateRestoreNetworkPolicy(networkPolicy: NetworkPolicy, chargingOnly: Boolean) {
        if (!galleryGuard()) return
        _state.update { current ->
            if (!current.gate.isUnlocked) return@update current
            val plan = current.restorePlan ?: return@update current
            if (plan.enqueuing) return@update current
            current.copy(restorePlan = plan.copy(networkPolicy = networkPolicy, chargingOnly = chargingOnly))
        }
    }

    fun setRestoreExplicitDuplicate(enabled: Boolean) {
        if (!galleryGuard()) return
        val plan = _state.value.restorePlan ?: return
        if (plan.enqueuing) return
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val currentPlan = _state.value.restorePlan ?: return@launchProtected
            if (currentPlan.enqueuing) return@launchProtected
            val storage = protectedQuery<Long?>(null) { localContentAccess.availableStorageBytes() }
            if (!canPublish(generation)) return@launchProtected
            val evaluated = evaluateRestorePlan(
                currentPlan.copy(explicitDuplicateRequested = enabled),
                storage,
                generation,
            )
            if (!canPublish(generation)) return@launchProtected
            _state.update { current ->
                if (!current.gate.isUnlocked || generation != protectedGeneration) return@update current
                val activePlan = current.restorePlan ?: return@update current
                if (activePlan.enqueuing || activePlan.backupIds != evaluated.backupIds) return@update current
                current.copy(restorePlan = evaluated)
            }
        }
    }

    fun confirmRestorePlan() {
        if (!galleryGuard()) return
        val initialPlan = _state.value.restorePlan ?: return
        if (initialPlan.enqueuing || restoreConfirmJob?.isActive == true) return
        if (_state.value.restoreOutcomes.values.any { it.startsWith("Queued") }) return
        restoreConfirmJob?.cancel()
        val generation = protectedGeneration
        restoreConfirmJob = launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val currentPlan = _state.value.restorePlan ?: return@launchProtected
            if (currentPlan.enqueuing) return@launchProtected
            if (_state.value.restoreOutcomes.values.any { it.startsWith("Queued") }) return@launchProtected
            _state.update { current ->
                if (!current.gate.isUnlocked || generation != protectedGeneration) return@update current
                val plan = current.restorePlan ?: return@update current
                if (plan.enqueuing) return@update current
                current.copy(restorePlan = plan.copy(enqueuing = true))
            }
            val plan = _state.value.restorePlan ?: return@launchProtected
            if (!plan.enqueuing) return@launchProtected
            val outcomes = LinkedHashMap(_state.value.restoreOutcomes)
            var queued = 0
            for (record in plan.records) {
                if (!canPublish(generation)) return@launchProtected
                val activePlan = _state.value.restorePlan ?: return@launchProtected
                // Re-read the current plan before each irreversible step: a stale captured plan
                // must not queue work if the active plan was dismissed/changed or the gate locked.
                if (!activePlan.enqueuing ||
                    activePlan.backupIds != plan.backupIds ||
                    activePlan.targetOption != plan.targetOption ||
                    activePlan.networkPolicy != plan.networkPolicy ||
                    activePlan.chargingOnly != plan.chargingOnly ||
                    activePlan.explicitDuplicateRequested != plan.explicitDuplicateRequested
                ) {
                    return@launchProtected
                }
                val planForRecord = activePlan
                val target = planForRecord.targetLocationRef(record)
                val outcome = planForRecord.preflightByBackup[record.id]
                if (outcome !is PreflightOutcome.Ready) {
                    val reason = when (outcome) {
                        is PreflightOutcome.Blocked -> outcome.detail
                        is PreflightOutcome.Wait -> outcome.detail
                        else -> "Preflight did not pass"
                    }
                    outcomes[record.id] = "Not queued: ${Redactor.redact(reason)}"
                    _state.update { current ->
                        if (!current.gate.isUnlocked || generation != protectedGeneration) current
                        else current.copy(restoreOutcomes = outcomes.toMap())
                    }
                    continue
                }
                val explicit = planForRecord.explicitDuplicateRequested
                val nonce = if (explicit) UUID.randomUUID().toString() else null
                if (!canPublish(generation)) return@launchProtected
                val result = try {
                    backupCoordinator.queueRestore(
                        remoteBackupId = record.id,
                        targetLocationRef = target,
                        networkPolicy = planForRecord.networkPolicy,
                        chargingOnly = planForRecord.chargingOnly,
                        explicitDuplicateRequested = explicit,
                        explicitDuplicateNonce = nonce,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    RestoreEnqueueResult.Rejected(ErrorCategory.UNKNOWN_REDACTED, "The restore could not be queued")
                }
                if (!canPublish(generation)) return@launchProtected
                outcomes[record.id] = when (result) {
                    is RestoreEnqueueResult.Enqueued -> {
                        queued++
                        if (result.created) "Queued for restore" else "Already queued for this location"
                    }
                    is RestoreEnqueueResult.Rejected -> {
                        val base = result.category?.userMessage ?: "Restore was rejected"
                        "Not queued: $base (${Redactor.redact(result.detail)})"
                    }
                }
                _state.update { current ->
                    if (!current.gate.isUnlocked || generation != protectedGeneration) current
                    else current.copy(restoreOutcomes = outcomes.toMap())
                }
            }
            if (!canPublish(generation)) return@launchProtected
            if (queued > 0) schedulerKick()
            _state.update { current ->
                if (!current.gate.isUnlocked || generation != protectedGeneration) return@update current
                val activePlan = current.restorePlan ?: return@update current
                current.copy(
                    restorePlan = activePlan.copy(enqueuing = false),
                    restoreOutcomes = outcomes,
                )
            }
            showMessage(
                if (queued > 0) {
                    "Queued $queued restore item(s). Originals are restored without alteration."
                } else {
                    "No restore items were queued. Review the messages above."
                },
            )
        }
    }

    fun dismissRestorePlan() {
        if (!galleryGuard()) return
        val plan = _state.value.restorePlan ?: return
        if (plan.enqueuing) return
        _state.update { current ->
            if (!current.gate.isUnlocked) current
            else if (current.restorePlan?.enqueuing == true) current
            else current.copy(restorePlan = null, restoreOutcomes = emptyMap())
        }
    }

    // ---------------------------------------------------------------------------------------------
    // T10 — Archive scan, reconciliation, verification and explicit remote deletion
    // ---------------------------------------------------------------------------------------------

    fun loadRecovery() {
        if (!galleryGuard()) return
        recoveryVersion++
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            recoveryVersion++
            _state.update { current ->
                if (!current.gate.isUnlocked) current
                else current.copy(recovery = current.recovery.copy(loading = true, error = null))
            }
            val scans = protectedQuery(emptyList<ArchiveScanRecord>()) { archiveScanRepository.getAll() }
            val all = protectedQuery(emptyList<RemoteBackupRecord>()) { remoteBackupRepository.getAll() }
            if (!canPublish(generation)) return@launchProtected
            allRecordsVersion++
            allRecords = all
            recoveryVersion++
            _state.update { current ->
                if (!current.gate.isUnlocked || generation != protectedGeneration) current else current.copy(
                    recovery = RecoveryUiState(
                        scanRecords = scans.sortedByDescending { scan -> scan.startedAtMillis },
                        unavailable = all.filter { record -> record.status == RemoteBackupStatus.REMOTE_UNAVAILABLE },
                        deletedRemote = all.filter { record -> record.status == RemoteBackupStatus.DELETED_REMOTE },
                        loading = false,
                        busy = false,
                        error = null,
                    ),
                )
            }
        }
    }

    private fun activeOrFirstDestination(): BackupDestination? {
        val destinations = _state.value.destinations
        return destinations.firstOrNull { it.activeForNewWork } ?: destinations.firstOrNull()
    }

    fun startArchiveScan() {
        if (!galleryGuard()) return
        val destination = activeOrFirstDestination()
        if (destination == null) {
            recoveryVersion++
            _state.update { current ->
                if (!current.gate.isUnlocked) current
                else current.copy(recovery = current.recovery.copy(error = "Refresh and select a destination before scanning."))
            }
            return
        }
        recoveryVersion++
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            recoveryVersion++
            _state.update { current ->
                if (!current.gate.isUnlocked) current
                else current.copy(recovery = current.recovery.copy(busy = true, error = null))
            }
            val outcome = try {
                protectedQuery<com.fcg.core.data.ArchiveReconstructionService.ScanOutcome?>(null) {
                    archiveReconstructionService.scanDestination(destination.id)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!canPublish(generation)) return@launchProtected
            if (outcome == null) {
                recoveryVersion++
                _state.update { current ->
                    if (!current.gate.isUnlocked || generation != protectedGeneration) current
                    else current.copy(recovery = current.recovery.copy(busy = false, error = "Archive scan could not run."))
                }
                return@launchProtected
            }
            val error = outcome.error?.let { errorText(it) }
            val failure = error ?: if (outcome.scan.state == ArchiveScanState.FAILED) {
                outcome.scan.lastErrorCategory?.userMessage ?: "Archive scan failed."
            } else {
                null
            }
            reloadRecoveryData(busy = false, error = failure, generation = generation)
            if (!canPublish(generation)) return@launchProtected
            val message = when {
                outcome.scan.state == ArchiveScanState.COMPLETED ->
                    "Archive scan completed: ${outcome.scan.pagesScanned} page(s), ${outcome.scan.itemsSeen} item(s) seen, ${outcome.scan.itemsReconstructed} reconstructed."
                else -> "Archive scan failed: ${error ?: outcome.scan.lastErrorCategory?.userMessage ?: "unknown error"}"
            }
            showMessage(message)
        }
    }

    fun resumeArchiveScan(scanId: com.fcg.core.model.ArchiveScanId) {
        if (!galleryGuard()) return
        recoveryVersion++
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            recoveryVersion++
            _state.update { current ->
                if (!current.gate.isUnlocked) current
                else current.copy(recovery = current.recovery.copy(busy = true, error = null))
            }
            val outcome = try {
                protectedQuery<com.fcg.core.data.ArchiveReconstructionService.ScanOutcome?>(null) {
                    archiveReconstructionService.resumeScan(scanId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!canPublish(generation)) return@launchProtected
            if (outcome == null) {
                recoveryVersion++
                _state.update { current ->
                    if (!current.gate.isUnlocked || generation != protectedGeneration) current
                    else current.copy(recovery = current.recovery.copy(busy = false, error = "Saved scan was not found."))
                }
                return@launchProtected
            }
            val error = outcome.error?.let { errorText(it) }
            reloadRecoveryData(busy = false, error = error, generation = generation)
            if (!canPublish(generation)) return@launchProtected
            showMessage(
                if (outcome.scan.state == ArchiveScanState.COMPLETED) {
                    "Archive scan resumed and completed: ${outcome.scan.itemsReconstructed} reconstructed."
                } else {
                    "Archive scan stopped: ${error ?: outcome.scan.lastErrorCategory?.userMessage ?: "unknown error"}"
                },
            )
        }
    }

    private suspend fun reloadRecoveryData(busy: Boolean, error: String?, generation: Long) {
        if (!canPublish(generation)) return
        val scans = protectedQuery(emptyList<ArchiveScanRecord>()) { archiveScanRepository.getAll() }
        if (!canPublish(generation)) return
        val all = protectedQuery(emptyList<RemoteBackupRecord>()) { remoteBackupRepository.getAll() }
        if (!canPublish(generation)) return
        allRecordsVersion++
        allRecords = all
        publishGallery(generation = generation)
        if (!canPublish(generation)) return
        recoveryVersion++
        _state.update { current ->
            if (!current.gate.isUnlocked || generation != protectedGeneration) return@update current
            current.copy(
                recovery = RecoveryUiState(
                    scanRecords = scans.sortedByDescending { scan -> scan.startedAtMillis },
                    unavailable = all.filter { record -> record.status == RemoteBackupStatus.REMOTE_UNAVAILABLE },
                    deletedRemote = all.filter { record -> record.status == RemoteBackupStatus.DELETED_REMOTE },
                    loading = false,
                    busy = busy,
                    error = error,
                ),
            )
        }
    }

    fun verifyRemote(backupId: RemoteBackupId) {
        if (!galleryGuard()) return
        val record = allRecords.firstOrNull { it.id == backupId }
            ?: confirmedRecords.firstOrNull { it.id == backupId }
            ?: _state.value.recovery.unavailable.firstOrNull { it.id == backupId }
        if (record == null) {
            showMessage("The remote backup was not found.")
            return
        }
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val result = try {
                backupCoordinator.queueVerifyRemote(
                    remoteBackupId = backupId,
                    destinationId = record.destinationId,
                    networkPolicy = NetworkPolicy.WIFI_ONLY,
                    chargingOnly = false,
                    requestNonce = UUID.randomUUID().toString(),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!canPublish(generation)) return@launchProtected
            when (result) {
                is VerifyRemoteEnqueueResult.Enqueued -> {
                    schedulerKick()
                    showMessage("Remote verification queued (Wi-Fi/ethernet only).")
                }
                is VerifyRemoteEnqueueResult.Rejected ->
                    showMessage("Verification not queued: ${result.category?.userMessage ?: "rejected"}")
                null -> showMessage("Verification not queued: rejected")
            }
        }
    }

    fun reconcileAvailability() {
        if (!galleryGuard()) return
        val destination = activeOrFirstDestination()
        if (destination == null) {
            showMessage("No destination is stored for availability checks.")
            return
        }
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val result = try {
                backupCoordinator.queueReconcile(
                    destinationId = destination.id,
                    networkPolicy = NetworkPolicy.WIFI_ONLY,
                    chargingOnly = false,
                    requestNonce = UUID.randomUUID().toString(),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!canPublish(generation)) return@launchProtected
            when (result) {
                is ReconcileEnqueueResult.Enqueued -> {
                    schedulerKick()
                    showMessage("Remote availability check queued (Wi-Fi/ethernet only).")
                }
                is ReconcileEnqueueResult.Rejected ->
                    showMessage("Availability check not queued: ${result.category?.userMessage ?: "rejected"}")
                null -> showMessage("Availability check not queued: rejected")
            }
        }
    }

    fun deleteRemoteCopy(backupId: RemoteBackupId) {
        if (!galleryGuard()) return
        val record = confirmedRecords.firstOrNull { it.id == backupId }
            ?: _state.value.recovery.unavailable.firstOrNull { it.id == backupId }
            ?: _state.value.recovery.deletedRemote.firstOrNull { it.id == backupId }
        if (record == null) {
            showMessage("The remote backup was not found.")
            return
        }
        if (record.status == RemoteBackupStatus.DELETED_REMOTE) {
            showMessage("This remote copy was already deleted.")
            return
        }
        val generation = protectedGeneration
        launchProtected {
            if (!canPublish(generation)) return@launchProtected
            val destination = protectedQuery<BackupDestination?>(null) {
                destinationRepository.getById(record.destinationId)
            }
            if (!canPublish(generation)) return@launchProtected
            if (destination == null || !destination.capabilities.canDelete) {
                showMessage("Remote deletion is not supported for this destination. Nothing was deleted.")
                return@launchProtected
            }
            if (!canPublish(generation)) return@launchProtected
            val result = try {
                backupCoordinator.queueDeleteRemote(
                    remoteBackupId = backupId,
                    networkPolicy = NetworkPolicy.WIFI_ONLY,
                    chargingOnly = false,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!canPublish(generation)) return@launchProtected
            when (result) {
                is DeleteRemoteEnqueueResult.Enqueued -> {
                    schedulerKick()
                    showMessage("Remote deletion queued (Wi-Fi/ethernet only). Your local copy is not touched.")
                }
                is DeleteRemoteEnqueueResult.Rejected ->
                    showMessage("Remote deletion not queued: ${result.category?.userMessage ?: "rejected"}")
                null -> showMessage("Remote deletion not queued: rejected")
            }
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                BackupViewModel(
                    gateway = container.gateway,
                    destinationRepository = container.destinationRepository,
                    ruleRepository = container.backupRuleRepository,
                    remoteBackupRepository = container.remoteBackupRepository,
                    localMediaRepository = container.localMediaRepository,
                    queueRepository = container.backupQueueRepository,
                    restoreHistoryRepository = container.restoreHistoryRepository,
                    archiveReconstructionService = container.archiveReconstructionService,
                    archiveScanRepository = container.archiveScanRepository,
                    autoBackupIngestionService = container.autoBackupIngestionService,
                    remoteMediaCache = container.remoteMediaCache,
                    backupCoordinator = container.backupCoordinator,
                    localContentAccess = container.localContentAccess,
                    authController = container.backupAuthController,
                    schedulerKick = { container.backupWorkScheduler.requestImmediatePump() },
                    clearThumbnailCaches = { container.clearThumbnailCaches() },
                )
            }
        }
    }
}
