package com.fcg.app.ui.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fcg.app.AppContainer
import com.fcg.app.platform.BackupAuthController
import com.fcg.core.data.ArchiveReconstructionService
import com.fcg.core.data.ArchiveScanRepository
import com.fcg.core.data.BackupCoordinator
import com.fcg.core.data.BackupQueueRepository
import com.fcg.core.data.BackupRuleRepository
import com.fcg.core.data.CacheEntryState
import com.fcg.core.data.CacheFetchResult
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
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow(
        BackupUiState(
            gate = authController.state.value,
            cacheUsage = remoteMediaCache.usage(),
        ),
    )
    val state: StateFlow<BackupUiState> = _state.asStateFlow()

    private var confirmedRecords: List<RemoteBackupRecord> = emptyList()
    private var allRecords: List<RemoteBackupRecord> = emptyList()
    private var localNames: Map<LocalMediaId, String> = emptyMap()
    private var rawWork: List<com.fcg.core.model.WorkItem> = emptyList()
    private var messageCounter: Long = 0L
    private var viewerFetchJob: Job? = null
    private var lastGalleryUnlocked: Boolean = false

    init {
        viewModelScope.launch {
            destinationRepository.observeAll().collect { destinations ->
                _state.update { it.copy(destinations = destinations) }
            }
        }
        viewModelScope.launch {
            remoteBackupRepository.observeConfirmed().collect { records ->
                confirmedRecords = records
                val localIds = withContext(ioDispatcher) {
                    runCatching { localMediaRepository.getAll().mapTo(HashSet()) { it.id } }.getOrDefault(emptySet())
                }
                if (isGalleryUnlocked()) {
                    publishGallery(localIds)
                }
            }
        }
        viewModelScope.launch {
            queueRepository.observeAll().collect { work ->
                rawWork = work
                refreshQueueView()
            }
        }
        viewModelScope.launch {
            remoteMediaCache.state.collect { cacheStates ->
                _state.update { current ->
                    if (isGalleryUnlocked() || current.remoteViewer == null) {
                        current.copy(
                            cacheStates = if (isGalleryUnlocked()) cacheStates else emptyMap(),
                            cacheUsage = remoteMediaCache.usage(),
                        )
                    } else {
                        current.copy(cacheStates = emptyMap(), cacheUsage = remoteMediaCache.usage())
                    }
                }
            }
        }
        viewModelScope.launch {
            authController.state.collect { auth ->
                _state.update { it.copy(gate = auth) }
                val unlocked = auth.isUnlocked
                if (unlocked != lastGalleryUnlocked) {
                    lastGalleryUnlocked = unlocked
                    if (unlocked) {
                        restoreProtectedState()
                    } else {
                        clearProtectedState()
                    }
                }
            }
        }
        refreshAuthStatus()
        refreshRules()
        refreshFolders()
        refreshQueueState()
        refreshCacheUsage()
    }

    // ---------------------------------------------------------------------------------------------
    // Lifecycle / refresh
    // ---------------------------------------------------------------------------------------------

    fun refreshForResume() {
        authController.refresh()
        refreshAuthStatus()
        refreshRules()
        refreshFolders()
        refreshQueueState()
        refreshCacheUsage()
        if (isGalleryUnlocked()) {
            refreshBackupGallery()
            loadRecovery()
        }
    }

    /** Re-evaluates local auth gate state so idle timeout/lockout expiry is reflected promptly. */
    fun refreshLocalAuthState() {
        authController.refresh()
    }

    private fun refreshFolders() {
        viewModelScope.launch {
            val folders = withContext(ioDispatcher) {
                runCatching { localMediaRepository.folderSummaries() }.getOrDefault(emptyList())
            }
            _state.update { it.copy(folders = folders) }
        }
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
        if (_state.value.auth.refreshing) return
        viewModelScope.launch {
            _state.update { it.copy(auth = it.auth.copy(refreshing = true, error = null)) }
            when (val result = gateway.authStatus()) {
                is GatewayResult.Success -> applyAuthStatus(result.value)
                is GatewayResult.Failure -> _state.update {
                    it.copy(
                        auth = it.auth.copy(
                            refreshing = false,
                            error = errorText(result.error),
                        ),
                    )
                }
            }
        }
    }

    fun beginAuthorization() {
        runAuthCommand(submittingState = true) { gateway.beginAuthorization() }
    }

    /** Sensitive input is passed transiently to the gateway and never stored in UI state or logs. */
    fun submitPhoneNumber(phoneNumber: String) {
        if (phoneNumber.isBlank()) {
            _state.update { it.copy(auth = it.auth.copy(error = "Enter a phone number to continue.")) }
            return
        }
        runAuthCommand { gateway.submitPhoneNumber(phoneNumber) }
    }

    /** Sensitive input is passed transiently to the gateway and never stored in UI state or logs. */
    fun submitVerificationCode(code: String) {
        if (code.isBlank()) {
            _state.update { it.copy(auth = it.auth.copy(error = "Enter the verification code.")) }
            return
        }
        runAuthCommand { gateway.submitVerificationCode(code) }
    }

    /** Sensitive input is passed transiently to the gateway and never stored in UI state or logs. */
    fun submitPassword(password: String) {
        if (password.isBlank()) {
            _state.update { it.copy(auth = it.auth.copy(error = "Enter the Telegram password.")) }
            return
        }
        runAuthCommand { gateway.submitPassword(password) }
    }

    fun cancelAuthorization() {
        runAuthCommand { gateway.cancelAuthorization() }
    }

    /**
     * Disconnects the local FCG session. Remote media is never deleted by logout; the UI obtains
     * explicit confirmation before calling this method.
     */
    fun logout() {
        viewModelScope.launch {
            _state.update { it.copy(auth = it.auth.copy(submitting = true, error = null)) }
            when (val result = gateway.logout()) {
                is GatewayResult.Success -> {
                    applyAuthStatus(result.value)
                    showMessage("Disconnected locally. Remote backups were not deleted.")
                }
                is GatewayResult.Failure -> _state.update {
                    it.copy(auth = it.auth.copy(submitting = false, error = errorText(result.error)))
                }
            }
        }
    }

    private fun runAuthCommand(
        submittingState: Boolean = true,
        command: suspend () -> GatewayResult<AuthStatus>,
    ) {
        if (_state.value.auth.submitting) return
        viewModelScope.launch {
            _state.update {
                it.copy(auth = it.auth.copy(submitting = submittingState, error = null))
            }
            when (val result = command()) {
                is GatewayResult.Success -> applyAuthStatus(result.value)
                is GatewayResult.Failure -> _state.update {
                    it.copy(auth = it.auth.copy(submitting = false, error = errorText(result.error)))
                }
            }
        }
    }

    private fun applyAuthStatus(status: AuthStatus) {
        _state.update {
            it.copy(
                auth = AuthUiState(
                    state = status.state,
                    accountRef = status.accountRef,
                    safeDetail = status.safeDetail,
                    refreshing = false,
                    submitting = false,
                    error = null,
                ),
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // T03 — Destinations
    // ---------------------------------------------------------------------------------------------

    fun refreshDestinations() {
        if (_state.value.destinationsRefreshing) return
        viewModelScope.launch {
            _state.update { it.copy(destinationsRefreshing = true, destinationsError = null) }
            when (val result = destinationRepository.refreshFromGateway()) {
                is GatewayResult.Success -> {
                    _state.update {
                        it.copy(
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
                    _state.update {
                        it.copy(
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
        if (_state.value.selectingDestinationId != null) return
        viewModelScope.launch {
            _state.update { it.copy(selectingDestinationId = destinationId.value) }
            val validation = try {
                destinationRepository.selectActiveDestination(destinationId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(selectingDestinationId = null) }
                showMessage("The destination could not be verified.")
                return@launch
            }
            _state.update {
                it.copy(destinations = destinationRepository.getAll(), selectingDestinationId = null)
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
        viewModelScope.launch {
            _state.update { it.copy(rulesLoading = true) }
            val rules = runCatching { ruleRepository.getRules() }.getOrDefault(emptyList())
            _state.update { it.copy(rules = rules, rulesLoading = false) }
        }
    }

    fun saveRule(rule: BackupRule, userConfirmedEnable: Boolean) {
        viewModelScope.launch {
            val saved = try {
                ruleRepository.saveRule(rule, userConfirmedEnable = userConfirmedEnable)
            } catch (_: IllegalArgumentException) {
                showMessage("Confirm enabling the rule before saving it.")
                return@launch
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showMessage("The backup rule could not be saved.")
                return@launch
            }
            _state.update { it.copy(rules = ruleRepository.getRules()) }
            if (saved.enabled && saved.includeExistingMedia && userConfirmedEnable) {
                ingestExistingMedia(trigger = "the confirmed rule")
            } else {
                showMessage(if (saved.enabled) "Rule saved and enabled." else "Rule saved. Automatic backup is off for this rule.")
            }
        }
    }

    fun setRuleEnabled(ruleId: BackupRuleId, enabled: Boolean, userConfirmed: Boolean) {
        viewModelScope.launch {
            val updated = try {
                ruleRepository.setEnabled(ruleId, enabled, userConfirmed)
            } catch (_: IllegalArgumentException) {
                showMessage("Enabling this rule requires explicit confirmation.")
                return@launch
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showMessage("The backup rule could not be updated.")
                return@launch
            }
            if (updated == null) {
                showMessage("The backup rule was not found.")
                return@launch
            }
            _state.update { it.copy(rules = ruleRepository.getRules()) }
            if (enabled && updated.includeExistingMedia && userConfirmed) {
                ingestExistingMedia(trigger = "the confirmed rule")
            } else {
                showMessage(if (enabled) "Rule enabled." else "Rule disabled.")
            }
        }
    }

    fun deleteRule(ruleId: BackupRuleId) {
        viewModelScope.launch {
            val deleted = ruleRepository.deleteRule(ruleId)
            _state.update { it.copy(rules = ruleRepository.getRules()) }
            showMessage(if (deleted) "Rule deleted." else "The backup rule was not found.")
        }
    }

    /** Explicit opt-in pass over existing media for rules that opted into existing media. */
    fun runExistingMediaOptIn() {
        viewModelScope.launch { ingestExistingMedia(trigger = "existing media") }
    }

    private suspend fun ingestExistingMedia(trigger: String) {
        val outcome = try {
            withContext(ioDispatcher) { autoBackupIngestionService.ingestExistingOptIn() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            showMessage("Automatic backup could not evaluate $trigger.")
            return
        }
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
        if (localIds.isEmpty()) {
            showMessage("Select local items to back up.")
            return
        }
        viewModelScope.launch {
            val items = localIds.mapNotNull { id -> localMediaRepository.getById(id) }
            val destination = destinationRepository.getActive()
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
                return@launch
            }
            _state.update {
                it.copy(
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
        _state.update { current ->
            val plan = current.manualBackup ?: return@update current
            if (plan.queueing || plan.finished) return@update current
            current.copy(manualBackup = plan.copy(networkPolicy = networkPolicy, chargingOnly = chargingOnly))
        }
    }

    fun confirmManualBackup() {
        val plan = _state.value.manualBackup ?: return
        if (plan.queueing || plan.finished) return
        val destination = plan.destination
        if (destination == null || !destination.canAcceptNewWork) {
            showMessage(plan.destinationProblem ?: "No active verified destination is available.")
            return
        }
        viewModelScope.launch {
            _state.update { current ->
                val currentPlan = current.manualBackup ?: return@update current
                current.copy(manualBackup = currentPlan.copy(queueing = true))
            }
            val updatedItems = ArrayList<ManualBackupItemUi>()
            var queued = 0
            var already = 0
            var rejected = 0
            for (entry in plan.items) {
                if (entry.preflight !is PreflightOutcome.Ready || entry.result != null) {
                    updatedItems += entry
                    continue
                }
                val result = try {
                    backupCoordinator.queueManualUpload(
                        localMediaId = entry.item.id,
                        destinationId = destination.id,
                        networkPolicy = plan.networkPolicy,
                        chargingOnly = plan.chargingOnly,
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
                    val currentPlan = current.manualBackup ?: return@update current
                    current.copy(manualBackup = currentPlan.copy(items = updatedItems.toList()))
                }
            }
            if (queued > 0) schedulerKick()
            val summary = buildString {
                append("Queued $queued item(s) for backup.")
                if (already > 0) append(" $already already backed up.")
                if (rejected > 0) append(" $rejected not queued.")
                append(" Originals are uploaded unchanged; nothing is compressed or split.")
            }
            _state.update { current ->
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
        val plan = _state.value.manualBackup ?: return
        if (plan.queueing) return
        _state.update { it.copy(manualBackup = null) }
    }

    // ---------------------------------------------------------------------------------------------
    // T06 — Queue controls and truthful progress
    // ---------------------------------------------------------------------------------------------

    private suspend fun refreshQueueView() {
        val locals = withContext(ioDispatcher) {
            runCatching { localMediaRepository.getAll() }.getOrDefault(emptyList())
        }
        val remote = withContext(ioDispatcher) {
            runCatching { remoteBackupRepository.getAll() }.getOrDefault(emptyList())
        }
        localNames = locals.associate { it.id to it.displayName }
        allRecords = remote
        val ui = rawWork.map { item ->
            WorkUiMapping.toUi(
                item = item,
                localName = item.localMediaId?.let { localNames[it] },
                remoteName = item.remoteBackupId
                    ?.let { id -> remote.firstOrNull { it.id == id }?.originalDisplayName },
            )
        }.sortedByDescending { it.item.updatedAtMillis }
        _state.update { it.copy(workItems = ui) }
    }

    fun refreshQueueState() {
        viewModelScope.launch {
            val paused = runCatching { queueRepository.isPaused() }.getOrDefault(false)
            _state.update { it.copy(queuePaused = paused) }
        }
    }

    fun pauseQueue() {
        if (_state.value.queueBusy) return
        viewModelScope.launch {
            _state.update { it.copy(queueBusy = true) }
            val paused = try {
                queueRepository.pauseAll()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(queueBusy = false) }
                showMessage("The queue could not be paused.")
                return@launch
            }
            val isPaused = runCatching { queueRepository.isPaused() }.getOrDefault(true)
            _state.update { it.copy(queuePaused = isPaused, queueBusy = false) }
            showMessage(
                "Queue paused. $paused waiting item(s) moved to Paused. Items already transferring finish their current step; no new item starts.",
            )
        }
    }

    fun resumeQueue() {
        if (_state.value.queueBusy) return
        viewModelScope.launch {
            _state.update { it.copy(queueBusy = true) }
            val resumed = try {
                queueRepository.resumeAll()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(queueBusy = false) }
                showMessage("The queue could not be resumed.")
                return@launch
            }
            val isPaused = runCatching { queueRepository.isPaused() }.getOrDefault(false)
            _state.update { it.copy(queuePaused = isPaused, queueBusy = false) }
            if (!isPaused) schedulerKick()
            showMessage("Queue resumed. $resumed paused item(s) returned to the queue.")
        }
    }

    fun retryWork(id: WorkItemId) {
        viewModelScope.launch {
            when (val result = try {
                queueRepository.retry(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }) {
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
        viewModelScope.launch {
            when (val result = try {
                queueRepository.cancel(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }) {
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
            val result = try {
                authController.unlock()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                UnlockResult.ProviderUnavailable
            }
            if (result is UnlockResult.Unlocked) {
                restoreProtectedState()
                refreshBackupGallery()
                loadRecovery()
            }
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
        showMessage("Backup Gallery is locked. Unlock with your device screen lock first.")
        return false
    }

    private fun clearProtectedState() {
        viewerFetchJob?.cancel()
        viewerFetchJob = null
        _state.update {
            it.copy(
                confirmedBackups = emptyList(),
                backupGalleryLoading = false,
                backupGalleryLoadedOnce = false,
                backupQuery = BackupGalleryQuery(),
                backupSelectionMode = false,
                selectedBackupIds = emptySet(),
                backupDetailsId = null,
                remoteViewer = null,
                restorePlan = null,
                restoreOutcomes = emptyMap(),
                recovery = RecoveryUiState(),
                cacheStates = emptyMap(),
            )
        }
    }

    private fun restoreProtectedState() {
        _state.update { it.copy(cacheStates = remoteMediaCache.state.value) }
    }

    private suspend fun publishGallery(localIds: Set<LocalMediaId>? = null) {
        if (!isGalleryUnlocked()) return
        val resolvedLocalIds = localIds ?: withContext(ioDispatcher) {
            runCatching { localMediaRepository.getAll().mapTo(HashSet()) { it.id } }.getOrDefault(emptySet())
        }
        val items = confirmedRecords
            .filter { it.status == RemoteBackupStatus.CONFIRMED }
            .map { record ->
                BackupGalleryQuerying.itemFor(
                    record = record,
                    localCopyInCatalogue = record.localMediaId?.let { it in resolvedLocalIds } == true,
                )
            }
        _state.update {
            it.copy(
                confirmedBackups = items,
                backupGalleryLoading = false,
                backupGalleryLoadedOnce = true,
            )
        }
    }

    fun refreshBackupGallery() {
        if (!galleryGuard()) return
        viewModelScope.launch {
            _state.update { it.copy(backupGalleryLoading = true) }
            val localIds = withContext(ioDispatcher) {
                runCatching { localMediaRepository.getAll().mapTo(HashSet()) { it.id } }.getOrDefault(emptySet())
            }
            publishGallery(localIds)
        }
    }

    fun setBackupSearch(text: String) {
        if (!isGalleryUnlocked()) return
        authController.markUserActivity()
        _state.update { it.copy(backupQuery = it.backupQuery.copy(search = text.take(200))) }
    }

    fun setBackupCategory(filter: BackupCategoryFilter) {
        if (!isGalleryUnlocked()) return
        authController.markUserActivity()
        _state.update { it.copy(backupQuery = it.backupQuery.copy(category = filter)) }
    }

    fun setBackupDateFilter(filter: BackupDateFilter) {
        if (!isGalleryUnlocked()) return
        authController.markUserActivity()
        _state.update { it.copy(backupQuery = it.backupQuery.copy(dateFilter = filter)) }
    }

    fun setBackupSort(sort: BackupSort) {
        if (!isGalleryUnlocked()) return
        authController.markUserActivity()
        _state.update { it.copy(backupQuery = it.backupQuery.copy(sort = sort)) }
    }

    fun clearBackupFilters() {
        if (!isGalleryUnlocked()) return
        authController.markUserActivity()
        _state.update {
            it.copy(backupQuery = BackupGalleryQuery(sort = it.backupQuery.sort))
        }
    }

    fun openBackupDetails(id: RemoteBackupId) {
        if (!galleryGuard()) return
        if (_state.value.confirmedBackups.none { it.record.id == id }) return
        authController.markUserActivity()
        _state.update { it.copy(backupDetailsId = id) }
    }

    fun closeBackupDetails() {
        _state.update { it.copy(backupDetailsId = null) }
    }

    fun setBackupSelectionMode(enabled: Boolean) {
        if (!galleryGuard()) return
        authController.markUserActivity()
        _state.update {
            it.copy(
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
            val next = if (id in current.selectedBackupIds) {
                current.selectedBackupIds - id
            } else {
                current.selectedBackupIds + id
            }
            current.copy(selectedBackupIds = next, backupSelectionMode = next.isNotEmpty())
        }
    }

    fun clearBackupSelection() {
        _state.update {
            it.copy(
                backupSelectionMode = false,
                selectedBackupIds = emptySet(),
                backupDetailsId = if (it.backupSelectionMode) null else it.backupDetailsId,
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
            it.copy(
                backupDetailsId = null,
                remoteViewer = RemoteViewerState(backupId = id, record = record),
            )
        }
    }

    fun closeRemoteViewer() {
        val viewerId = _state.value.remoteViewer?.backupId
        viewerFetchJob?.cancel()
        viewerFetchJob = null
        if (viewerId != null) {
            // Leaving the viewer cancels an unfinished on-demand fetch; cached files stay cached.
            if (_state.value.cacheStates[viewerId] is CacheEntryState.Downloading) {
                remoteMediaCache.cancel(viewerId)
            }
        }
        _state.update { it.copy(remoteViewer = null, cacheUsage = remoteMediaCache.usage()) }
    }

    fun requestRemoteViewerFetch() {
        if (!galleryGuard()) return
        val viewer = _state.value.remoteViewer ?: return
        if (_state.value.cacheStates[viewer.backupId] is CacheEntryState.Downloading) return
        val record = confirmedRecords.firstOrNull {
            it.id == viewer.backupId && it.status == RemoteBackupStatus.CONFIRMED
        } ?: return
        authController.markUserActivity()
        _state.update {
            it.copy(remoteViewer = viewer.copy(explicitFetchRequested = true))
        }
        viewerFetchJob?.cancel()
        viewerFetchJob = viewModelScope.launch {
            try {
                when (val result = remoteMediaCache.fetch(record)) {
                    is CacheFetchResult.Ready -> Unit
                    is CacheFetchResult.Failed ->
                        showMessage("Remote item could not be downloaded: ${result.category.userMessage}")
                    CacheFetchResult.Cancelled -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showMessage("Remote item could not be downloaded.")
            } finally {
                _state.update { it.copy(cacheUsage = remoteMediaCache.usage()) }
            }
        }
    }

    fun cancelRemoteViewerFetch() {
        val viewer = _state.value.remoteViewer ?: return
        remoteMediaCache.cancel(viewer.backupId)
        _state.update { it.copy(cacheUsage = remoteMediaCache.usage()) }
    }

    fun evictCachedBackup(id: RemoteBackupId) {
        if (!galleryGuard()) return
        remoteMediaCache.evict(id)
        _state.update { it.copy(cacheUsage = remoteMediaCache.usage()) }
        showMessage("Removed this item from the app cache. Remote backups and restored files are unchanged.")
    }

    /** Clears only app-private cached downloads. Never deletes remote backups or MediaStore restores. */
    fun clearRemoteCache() {
        val result = remoteMediaCache.clear()
        _state.update { it.copy(cacheUsage = remoteMediaCache.usage()) }
        showMessage(
            "Cleared ${result.entriesRemoved} cached item(s). Remote backups, local media and restored files are unchanged.",
        )
    }

    fun refreshCacheUsage() {
        _state.update { it.copy(cacheUsage = remoteMediaCache.usage()) }
    }

    // ---------------------------------------------------------------------------------------------
    // T09 — Restore planning, duplicate nonce and batch queueing
    // ---------------------------------------------------------------------------------------------

    fun prepareRestorePlan(backupIds: List<RemoteBackupId>) {
        if (!galleryGuard()) return
        val ids = backupIds.distinct().filter { id -> confirmedRecords.any { it.id == id && it.status == RemoteBackupStatus.CONFIRMED } }
        if (ids.isEmpty()) {
            showMessage("Only confirmed backups can be restored.")
            return
        }
        viewModelScope.launch {
            val records = ids.mapNotNull { id -> confirmedRecords.firstOrNull { it.id == id } }
            val storage = runCatching { localContentAccess.availableStorageBytes() }.getOrNull()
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
            val evaluated = evaluateRestorePlan(base, storage)
            _state.update { it.copy(restorePlan = evaluated, restoreOutcomes = emptyMap()) }
        }
    }

    private suspend fun evaluateRestorePlan(plan: RestorePlanUi, storage: Long?): RestorePlanUi {
        val destinations = runCatching { destinationRepository.getAll() }.getOrDefault(emptyList())
        val duplicateIds = LinkedHashSet<RemoteBackupId>()
        val preflight = LinkedHashMap<RemoteBackupId, PreflightOutcome>()
        for (record in plan.records) {
            val target = plan.targetLocationRef(record)
            val alreadyRestored = runCatching {
                restoreHistoryRepository.hasCompletedRestore(record.id, target)
            }.getOrDefault(false)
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
        val plan = _state.value.restorePlan ?: return
        if (plan.enqueuing) return
        if (!canUseTargetOption(plan.records, option)) {
            showMessage("Files other than photos and videos restore only to Downloads. Choose Downloads for this plan.")
            return
        }
        viewModelScope.launch {
            val storage = runCatching { localContentAccess.availableStorageBytes() }.getOrNull()
            val evaluated = evaluateRestorePlan(plan.copy(targetOption = option), storage)
            _state.update { it.copy(restorePlan = evaluated) }
        }
    }

    fun updateRestoreNetworkPolicy(networkPolicy: NetworkPolicy, chargingOnly: Boolean) {
        _state.update { current ->
            val plan = current.restorePlan ?: return@update current
            if (plan.enqueuing) return@update current
            current.copy(restorePlan = plan.copy(networkPolicy = networkPolicy, chargingOnly = chargingOnly))
        }
    }

    fun setRestoreExplicitDuplicate(enabled: Boolean) {
        val plan = _state.value.restorePlan ?: return
        if (plan.enqueuing) return
        viewModelScope.launch {
            val storage = runCatching { localContentAccess.availableStorageBytes() }.getOrNull()
            val evaluated = evaluateRestorePlan(plan.copy(explicitDuplicateRequested = enabled), storage)
            _state.update { it.copy(restorePlan = evaluated) }
        }
    }

    fun confirmRestorePlan() {
        val plan = _state.value.restorePlan ?: return
        if (plan.enqueuing) return
        if (_state.value.restoreOutcomes.values.any { it.startsWith("Queued") }) return
        viewModelScope.launch {
            _state.update { current ->
                val currentPlan = current.restorePlan ?: return@update current
                current.copy(restorePlan = currentPlan.copy(enqueuing = true))
            }
            val outcomes = LinkedHashMap(_state.value.restoreOutcomes)
            var queued = 0
            for (record in plan.records) {
                val target = plan.targetLocationRef(record)
                val outcome = plan.preflightByBackup[record.id]
                if (outcome !is PreflightOutcome.Ready) {
                    val reason = when (outcome) {
                        is PreflightOutcome.Blocked -> outcome.detail
                        is PreflightOutcome.Wait -> outcome.detail
                        else -> "Preflight did not pass"
                    }
                    outcomes[record.id] = "Not queued: ${Redactor.redact(reason)}"
                    continue
                }
                val explicit = plan.explicitDuplicateRequested
                val nonce = if (explicit) UUID.randomUUID().toString() else null
                val result = try {
                    backupCoordinator.queueRestore(
                        remoteBackupId = record.id,
                        targetLocationRef = target,
                        networkPolicy = plan.networkPolicy,
                        chargingOnly = plan.chargingOnly,
                        explicitDuplicateRequested = explicit,
                        explicitDuplicateNonce = nonce,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    RestoreEnqueueResult.Rejected(ErrorCategory.UNKNOWN_REDACTED, "The restore could not be queued")
                }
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
                _state.update { it.copy(restoreOutcomes = outcomes.toMap()) }
            }
            if (queued > 0) schedulerKick()
            _state.update { current ->
                val currentPlan = current.restorePlan ?: return@update current
                current.copy(
                    restorePlan = currentPlan.copy(enqueuing = false),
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
        val plan = _state.value.restorePlan ?: return
        if (plan.enqueuing) return
        _state.update { it.copy(restorePlan = null, restoreOutcomes = emptyMap()) }
    }

    // ---------------------------------------------------------------------------------------------
    // T10 — Archive scan, reconciliation, verification and explicit remote deletion
    // ---------------------------------------------------------------------------------------------

    fun loadRecovery() {
        if (!isGalleryUnlocked()) return
        viewModelScope.launch {
            _state.update { current ->
                current.copy(recovery = current.recovery.copy(loading = true, error = null))
            }
            val scans = withContext(ioDispatcher) {
                runCatching { archiveScanRepository.getAll() }.getOrDefault(emptyList())
            }
            val all = withContext(ioDispatcher) {
                runCatching { remoteBackupRepository.getAll() }.getOrDefault(emptyList())
            }
            allRecords = all
            val unavailable = all.filter { it.status == RemoteBackupStatus.REMOTE_UNAVAILABLE }
            val deleted = all.filter { it.status == RemoteBackupStatus.DELETED_REMOTE }
            _state.update {
                it.copy(
                    recovery = RecoveryUiState(
                        scanRecords = scans.sortedByDescending { scan -> scan.startedAtMillis },
                        unavailable = unavailable,
                        deletedRemote = deleted,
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
            _state.update { it.copy(recovery = it.recovery.copy(error = "Refresh and select a destination before scanning.")) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(recovery = it.recovery.copy(busy = true, error = null)) }
            val outcome = try {
                withContext(ioDispatcher) { archiveReconstructionService.scanDestination(destination.id) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(recovery = it.recovery.copy(busy = false, error = "Archive scan could not run.")) }
                return@launch
            }
            val error = outcome.error?.let { errorText(it) }
            reloadRecoveryData(busy = false, error = error ?: if (outcome.scan.state == ArchiveScanState.FAILED) {
                outcome.scan.lastErrorCategory?.userMessage ?: "Archive scan failed."
            } else null)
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
        viewModelScope.launch {
            _state.update { it.copy(recovery = it.recovery.copy(busy = true, error = null)) }
            val outcome = try {
                withContext(ioDispatcher) { archiveReconstructionService.resumeScan(scanId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(recovery = it.recovery.copy(busy = false, error = "Archive scan could not resume.")) }
                return@launch
            }
            if (outcome == null) {
                _state.update { it.copy(recovery = it.recovery.copy(busy = false, error = "Saved scan was not found.")) }
                return@launch
            }
            val error = outcome.error?.let { errorText(it) }
            reloadRecoveryData(busy = false, error = error)
            showMessage(
                if (outcome.scan.state == ArchiveScanState.COMPLETED) {
                    "Archive scan resumed and completed: ${outcome.scan.itemsReconstructed} reconstructed."
                } else {
                    "Archive scan stopped: ${error ?: outcome.scan.lastErrorCategory?.userMessage ?: "unknown error"}"
                },
            )
        }
    }

    private suspend fun reloadRecoveryData(busy: Boolean, error: String?) {
        val scans = withContext(ioDispatcher) {
            runCatching { archiveScanRepository.getAll() }.getOrDefault(emptyList())
        }
        val all = withContext(ioDispatcher) {
            runCatching { remoteBackupRepository.getAll() }.getOrDefault(emptyList())
        }
        allRecords = all
        if (isGalleryUnlocked()) {
            publishGallery()
            _state.update {
                it.copy(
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
        viewModelScope.launch {
            val result = backupCoordinator.queueVerifyRemote(
                remoteBackupId = backupId,
                destinationId = record.destinationId,
                networkPolicy = NetworkPolicy.WIFI_ONLY,
                chargingOnly = false,
                requestNonce = UUID.randomUUID().toString(),
            )
            when (result) {
                is VerifyRemoteEnqueueResult.Enqueued -> {
                    schedulerKick()
                    showMessage("Remote verification queued (Wi-Fi/ethernet only).")
                }
                is VerifyRemoteEnqueueResult.Rejected ->
                    showMessage("Verification not queued: ${result.category?.userMessage ?: "rejected"}")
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
        viewModelScope.launch {
            val result = backupCoordinator.queueReconcile(
                destinationId = destination.id,
                networkPolicy = NetworkPolicy.WIFI_ONLY,
                chargingOnly = false,
                requestNonce = UUID.randomUUID().toString(),
            )
            when (result) {
                is ReconcileEnqueueResult.Enqueued -> {
                    schedulerKick()
                    showMessage("Remote availability check queued (Wi-Fi/ethernet only).")
                }
                is ReconcileEnqueueResult.Rejected ->
                    showMessage("Availability check not queued: ${result.category?.userMessage ?: "rejected"}")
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
        viewModelScope.launch {
            val destination = destinationRepository.getById(record.destinationId)
            if (destination == null || !destination.capabilities.canDelete) {
                showMessage("Remote deletion is not supported for this destination. Nothing was deleted.")
                return@launch
            }
            val result = backupCoordinator.queueDeleteRemote(
                remoteBackupId = backupId,
                networkPolicy = NetworkPolicy.WIFI_ONLY,
                chargingOnly = false,
            )
            when (result) {
                is DeleteRemoteEnqueueResult.Enqueued -> {
                    schedulerKick()
                    showMessage("Remote deletion queued (Wi-Fi/ethernet only). Your local copy is not touched.")
                }
                is DeleteRemoteEnqueueResult.Rejected ->
                    showMessage("Remote deletion not queued: ${result.category?.userMessage ?: "rejected"}")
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
                )
            }
        }
    }
}
