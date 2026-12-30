package com.fcg.app.ui.local

import android.content.IntentSender
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fcg.app.AppContainer
import com.fcg.app.platform.AndroidShareService
import com.fcg.app.platform.LocalDeleteCoordinator
import com.fcg.app.platform.MediaPermissionRequests
import com.fcg.app.platform.PermissionUiStatus
import com.fcg.app.platform.UiPreferences
import com.fcg.core.data.AutoBackupIngestionService
import com.fcg.core.data.LocalMediaRepository
import com.fcg.core.media.MediaPermissionInspector
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaQuery
import com.fcg.core.model.LocalMediaSort
import com.fcg.core.model.LocalMediaSource
import com.fcg.core.model.LocalMediaVisibility
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaPermissionSnapshot
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.TimeProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface GalleryEvent {
    data class LaunchOsDeleteConfirmation(
        val operationId: String,
        val intentSender: IntentSender,
    ) : GalleryEvent
}

/**
 * Single presentation state holder for onboarding-driven local gallery browsing, selection, local
 * actions and viewers. All persisted truth stays in the Phase 1 repositories; this class keeps
 * only transient UI state (filters, loaded pages, selection, viewer position, messages).
 */
class GalleryViewModel(
    private val repository: LocalMediaRepository,
    private val mediaSource: LocalMediaSource,
    private val permissionInspector: MediaPermissionInspector,
    private val preferences: UiPreferences,
    private val deleteCoordinator: LocalDeleteCoordinator,
    private val shareService: AndroidShareService,
    private val clock: TimeProvider = TimeProvider { System.currentTimeMillis() },
    private val sdkInt: Int = Build.VERSION.SDK_INT,
    private val autoBackupIngestionService: AutoBackupIngestionService? = null,
    private val requestQueuePump: () -> Unit = {},
) : ViewModel() {
    private val initialSnapshot: MediaPermissionSnapshot = permissionInspector.inspect(clock.nowMillis())
    private val _state = MutableStateFlow(
        GalleryUiState(
            permissionSnapshot = initialSnapshot,
            permissionStatus = MediaPermissionRequests.evaluateWithoutRationale(
                initialSnapshot,
                preferences.state.value.mediaPermissionRequested,
            ),
        ),
    )
    val state: StateFlow<GalleryUiState> = _state.asStateFlow()

    private val eventChannel = Channel<GalleryEvent>(Channel.BUFFERED)
    val events: Flow<GalleryEvent> = eventChannel.receiveAsFlow()

    private var lastSnapshot: MediaPermissionSnapshot? = null
    private var lastAnyRationale: Boolean = false
    private var reloadJob: Job? = null
    private var loadMoreJob: Job? = null
    private var folderJob: Job? = null
    private var discoveryJob: Job? = null
    private var messageJob: Job? = null
    private var pendingOsOperationId: String? = null
    private var deleteInProgress: Boolean = false
    private var messageCounter: Long = 0L
    private var savedVisibleFilters: GalleryFilters? = null
    private val videoPositions = HashMap<String, Long>()

    init {
        viewModelScope.launch {
            repository.observeCatalogueChanges().collect {
                reloadLoadedWindow(reset = false)
                reloadFolders()
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Permissions, onboarding and discovery
    // ---------------------------------------------------------------------------------------------

    fun completeOnboarding() {
        preferences.setOnboardingCompleted(true)
    }

    fun onPermissionRequestLaunched() {
        preferences.setMediaPermissionRequested(true)
    }

    fun onResume(rationale: (String) -> Boolean) {
        refreshPermission(rationale, forceDiscovery = false)
    }

    fun onPermissionResult(rationale: (String) -> Boolean) {
        preferences.setMediaPermissionRequested(true)
        refreshPermission(rationale, forceDiscovery = true)
    }

    fun requestRefresh() {
        refreshPermissionWithStoredRationale(forceDiscovery = true)
    }

    private fun refreshPermission(rationale: (String) -> Boolean, forceDiscovery: Boolean) {
        lastAnyRationale = MediaPermissionRequests.permissionsForSdk(sdkInt).any { permission ->
            try {
                rationale(permission)
            } catch (_: Exception) {
                false
            }
        }
        val now = clock.nowMillis()
        val snapshot = permissionInspector.inspect(now)
        val status = MediaPermissionRequests.evaluate(
            snapshot = snapshot,
            sdkInt = sdkInt,
            requestedBefore = preferences.state.value.mediaPermissionRequested,
            shouldShowRationale = rationale,
        )
        val previous = lastSnapshot
        val changed = previous == null ||
            previous.state != snapshot.state ||
            previous.availableCategories != snapshot.availableCategories
        lastSnapshot = snapshot
        val accessLost = snapshot.state == MediaPermissionState.DENIED ||
            snapshot.state == MediaPermissionState.UNKNOWN
        val wasHiddenMode = _state.value.filters.visibility == LocalMediaVisibility.HIDDEN
        _state.update { current ->
            val restoreVisible = if (accessLost && current.filters.visibility == LocalMediaVisibility.HIDDEN) {
                savedVisibleFilters?.copy(visibility = LocalMediaVisibility.VISIBLE) ?: GalleryFilters()
            } else {
                current.filters
            }
            current.copy(
                permissionSnapshot = snapshot,
                permissionStatus = status,
                filters = restoreVisible,
                viewMode = if (accessLost) GalleryViewMode.TIMELINE else current.viewMode,
                selectionMode = if (accessLost) false else current.selectionMode,
                selectedIds = if (accessLost) emptySet() else current.selectedIds,
                deleteDialogIds = if (accessLost) emptySet() else current.deleteDialogIds,
                viewer = if (accessLost) null else current.viewer,
                player = if (accessLost) null else current.player,
                detailsId = if (accessLost) null else current.detailsId,
            )
        }
        if (accessLost && wasHiddenMode) {
            savedVisibleFilters = null
            reloadLoadedWindow(reset = true)
        }
        if (changed || forceDiscovery) runDiscovery()
    }

    private fun refreshPermissionWithStoredRationale(forceDiscovery: Boolean) {
        val status = when (_state.value.permissionSnapshot.state) {
            MediaPermissionState.FULL -> PermissionUiStatus.FULL
            MediaPermissionState.PARTIAL -> PermissionUiStatus.PARTIAL
            MediaPermissionState.DENIED, MediaPermissionState.UNKNOWN ->
                if (lastAnyRationale) {
                    PermissionUiStatus.DENIED_REQUESTABLE
                } else if (preferences.state.value.mediaPermissionRequested) {
                    PermissionUiStatus.DENIED_PERMANENT
                } else {
                    PermissionUiStatus.DENIED_INITIAL
                }
        }
        _state.update { it.copy(permissionStatus = status) }
        if (forceDiscovery) runDiscovery()
    }

    private fun runDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = viewModelScope.launch {
            _state.update { it.copy(discovery = it.discovery.copy(isScanning = true, failed = false)) }
            try {
                val now = clock.nowMillis()
                val result = mediaSource.discover(now)
                val previousState = repository.sourceState(mediaSource.sourceKind)
                val previousIdentities = repository.getAll()
                    .filter { it.sourceKind == mediaSource.sourceKind }
                    .mapTo(HashSet()) { it.sourceIdentity }
                val hadPriorDiscovery = previousState != null &&
                    previousState.lastScanAtMillis > 0L
                repository.applyDiscovery(
                    sourceKind = mediaSource.sourceKind,
                    result = result,
                    fullScan = true,
                    nowMillis = now,
                )
                lastSnapshot = result.permission
                val evaluated = evaluateFromStoredRationale(result.permission)
                _state.update { current ->
                    current.copy(
                        permissionSnapshot = result.permission,
                        permissionStatus = evaluated,
                        discovery = DiscoveryState(
                            isScanning = false,
                            failures = result.failures.size,
                            failed = false,
                        ),
                    )
                }
                runAutomaticBackupIngestion(
                    previousIdentities = previousIdentities,
                    hadPriorDiscovery = hadPriorDiscovery,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update {
                    it.copy(discovery = it.discovery.copy(isScanning = false, failed = true))
                }
            }
        }
    }

    /**
     * A4 automatic ingestion runs after a real discovery scan using the prior catalogue snapshot
     * to distinguish newly discovered media. Existing media is only eligible through an explicit
     * confirmed rule opt-in, and nothing is enqueued unless a rule is enabled and confirmed.
     */
    private suspend fun runAutomaticBackupIngestion(
        previousIdentities: Set<String>,
        hadPriorDiscovery: Boolean,
    ) {
        val service = autoBackupIngestionService ?: return
        val outcome = try {
            service.ingestScan(
                previousSourceIdentities = previousIdentities,
                hadPriorDiscovery = hadPriorDiscovery,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return
        }
        if (outcome.enqueued > 0) requestQueuePump()
    }

    private fun evaluateFromStoredRationale(snapshot: MediaPermissionSnapshot): PermissionUiStatus =
        when (snapshot.state) {
            MediaPermissionState.FULL -> PermissionUiStatus.FULL
            MediaPermissionState.PARTIAL -> PermissionUiStatus.PARTIAL
            MediaPermissionState.DENIED, MediaPermissionState.UNKNOWN -> when {
                lastAnyRationale -> PermissionUiStatus.DENIED_REQUESTABLE
                preferences.state.value.mediaPermissionRequested -> PermissionUiStatus.DENIED_PERMANENT
                else -> PermissionUiStatus.DENIED_INITIAL
            }
        }

    // ---------------------------------------------------------------------------------------------
    // Query, filters, paging, folders
    // ---------------------------------------------------------------------------------------------

    fun onSearchChange(text: String) {
        val next = text.take(MAX_SEARCH_LENGTH)
        updateFilters { it.copy(search = next) }
    }

    fun selectCategory(category: MediaCategory?) {
        updateFilters { it.copy(category = category) }
    }

    fun setSort(sort: LocalMediaSort) {
        updateFilters { it.copy(sort = sort) }
    }

    fun setDatePreset(preset: DateFilterPreset) {
        updateFilters { it.copy(datePreset = preset) }
    }

    fun setFolderFilter(folderId: String?, folderName: String?) {
        updateFilters {
            it.copy(
                folderId = folderId,
                folderName = folderName,
                unknownFolderOnly = false,
            )
        }
        _state.update { it.copy(viewMode = GalleryViewMode.TIMELINE) }
    }

    fun setUnknownFolderFilter() {
        updateFilters {
            it.copy(
                folderId = null,
                folderName = "Unknown folder",
                unknownFolderOnly = true,
            )
        }
        _state.update { it.copy(viewMode = GalleryViewMode.TIMELINE) }
    }

    fun clearFolderFilter() {
        updateFilters { it.copy(folderId = null, folderName = null, unknownFolderOnly = false) }
    }

    fun clearFilters() {
        updateFilters { current ->
            current.copy(
                category = null,
                folderId = null,
                folderName = null,
                unknownFolderOnly = false,
                datePreset = DateFilterPreset.ANY,
                search = "",
                sort = LocalMediaSort.NEWEST_FIRST,
            )
        }
    }

    fun setViewMode(mode: GalleryViewMode) {
        val current = _state.value
        if (mode == current.viewMode) return
        if (mode == GalleryViewMode.ALBUMS && current.isHiddenMode) return
        if (mode == GalleryViewMode.ALBUMS) {
            // Albums show every visible folder; entering Albums clears timeline-only filters.
            val visibleFilters = GalleryFilters(visibility = current.filters.visibility)
            val hadFilters = current.filters != visibleFilters
            _state.update { state ->
                state.copy(
                    viewMode = mode,
                    filters = visibleFilters,
                    selectionMode = false,
                    selectedIds = emptySet(),
                    detailsId = null,
                    viewer = null,
                    player = null,
                    deleteDialogIds = emptySet(),
                )
            }
            if (hadFilters) reloadLoadedWindow(reset = true)
        } else {
            _state.update { it.copy(viewMode = mode) }
        }
    }

    fun loadNextPage() {
        val current = _state.value
        if (current.isLoading || current.isLoadingMore || !current.hasMore) return
        val filters = current.filters
        val offset = current.entries.size
        loadMoreJob = viewModelScope.launch {
            _state.update { it.copy(isLoadingMore = true) }
            try {
                val page = repository.queryPageWithRelations(
                    queryFor(filters, LocalMediaQuery.DEFAULT_PAGE_SIZE, offset),
                )
                val pageEntries = page.entries.map(GalleryFormatting::entryFrom)
                _state.update { state ->
                    val existing = state.entries.mapTo(HashSet()) { it.item.id }
                    val appended = pageEntries.filter { it.item.id !in existing }
                    val merged = state.entries + appended
                    val hasMore = page.hasMore && appended.isNotEmpty()
                    state.copy(
                        entries = merged,
                        totalCount = page.totalCount,
                        hasMore = hasMore,
                        isLoadingMore = false,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    private fun updateFilters(transform: (GalleryFilters) -> GalleryFilters) {
        val current = _state.value.filters
        val next = transform(current)
        if (next == current) return
        if (next.visibility != current.visibility) return
        _state.update { state ->
            state.copy(
                filters = next,
                selectionMode = false,
                selectedIds = emptySet(),
                detailsId = null,
                viewer = null,
                player = null,
                deleteDialogIds = emptySet(),
            )
        }
        reloadLoadedWindow(reset = true)
    }

    private fun reloadLoadedWindow(reset: Boolean) {
        reloadJob?.cancel()
        loadMoreJob?.cancel()
        _state.update { state ->
            if (reset) {
                state.copy(
                    entries = emptyList(),
                    totalCount = 0,
                    hasMore = false,
                    isLoading = true,
                    isLoadingMore = false,
                    isLoadedOnce = state.isLoadedOnce,
                )
            } else {
                state.copy(
                    isLoading = state.entries.isEmpty(),
                    isLoadingMore = false,
                )
            }
        }
        val filters = _state.value.filters
        val existingCount = _state.value.entries.size
        val windowLimit = if (reset) {
            LocalMediaQuery.DEFAULT_PAGE_SIZE
        } else {
            maxOf(
                LocalMediaQuery.DEFAULT_PAGE_SIZE,
                ((existingCount + LocalMediaQuery.DEFAULT_PAGE_SIZE - 1) / LocalMediaQuery.DEFAULT_PAGE_SIZE) *
                    LocalMediaQuery.DEFAULT_PAGE_SIZE,
            )
        }
        reloadJob = viewModelScope.launch {
            try {
                val page = repository.queryPageWithRelations(queryFor(filters, windowLimit, 0))
                applyFirstWindow(page.entries.map(GalleryFormatting::entryFrom), page.totalCount, page.hasMore)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(isLoading = false, isLoadedOnce = true) }
            }
        }
    }

    private suspend fun applyFirstWindow(
        entries: List<LocalMediaEntryUi>,
        totalCount: Int,
        hasMore: Boolean,
    ) {
        _state.update { state ->
            val validIds = entries.mapTo(HashSet()) { it.item.id }
            val nextSelected = state.selectedIds.filterTo(LinkedHashSet()) { it in validIds }
            val detailsAlive = state.detailsId?.takeIf { it in validIds }
            val nextViewer = syncViewer(state.viewer, entries)
            val nextPlayer = state.player?.let { player ->
                entries.firstOrNull { it.item.id == player.entry.item.id }?.let { PlayerState(it) }
            }
            state.copy(
                entries = entries,
                totalCount = totalCount,
                hasMore = hasMore,
                isLoading = false,
                isLoadingMore = false,
                isLoadedOnce = true,
                selectedIds = nextSelected,
                detailsId = detailsAlive,
                viewer = nextViewer,
                player = nextPlayer,
            )
        }
    }

    private fun syncViewer(viewer: ViewerState?, entries: List<LocalMediaEntryUi>): ViewerState? {
        if (viewer == null) return null
        val byId = entries.associateBy { it.item.id }
        val mapped = viewer.entries.mapNotNull { byId[it.item.id] }
        if (mapped.isEmpty()) return null
        val currentStillPresent = mapped.any { it.item.id == viewer.currentId }
        if (!currentStillPresent) return null
        return ViewerState(entries = mapped, currentId = viewer.currentId)
    }

    private fun reloadFolders() {
        folderJob?.cancel()
        folderJob = viewModelScope.launch {
            try {
                val folders = repository.folderSummaries(null)
                _state.update { it.copy(folders = folders) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Folder aggregates refresh on the next catalogue change.
            }
        }
    }

    private fun queryFor(filters: GalleryFilters, limit: Int, offset: Int): LocalMediaQuery {
        val daysBack = filters.datePreset.daysBack
        val dateFrom = daysBack?.let { days ->
            (clock.nowMillis() - days.toLong() * 24L * 60L * 60L * 1000L).coerceAtLeast(0L)
        }
        return LocalMediaQuery(
            visibility = filters.visibility,
            category = filters.category,
            folderId = filters.folderId,
            unknownFolderOnly = filters.unknownFolderOnly,
            search = filters.search.takeIf { it.isNotBlank() },
            dateFromMillis = dateFrom,
            unknownDateOnly = filters.datePreset == DateFilterPreset.UNKNOWN_DATE,
            sort = filters.sort,
            limit = limit,
            offset = offset,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Hidden manager mode
    // ---------------------------------------------------------------------------------------------

    fun enterHiddenMode() {
        val current = _state.value
        if (current.filters.visibility == LocalMediaVisibility.HIDDEN) return
        savedVisibleFilters = current.filters
        reloadJob?.cancel()
        loadMoreJob?.cancel()
        _state.update { state ->
            state.copy(
                filters = GalleryFilters(visibility = LocalMediaVisibility.HIDDEN),
                viewMode = GalleryViewMode.TIMELINE,
                entries = emptyList(),
                totalCount = 0,
                hasMore = false,
                isLoading = true,
                selectionMode = false,
                selectedIds = emptySet(),
                detailsId = null,
                viewer = null,
                player = null,
                deleteDialogIds = emptySet(),
            )
        }
        reloadLoadedWindow(reset = true)
    }

    fun exitHiddenMode() {
        val current = _state.value
        if (current.filters.visibility != LocalMediaVisibility.HIDDEN) return
        val restore = savedVisibleFilters ?: GalleryFilters()
        savedVisibleFilters = null
        reloadJob?.cancel()
        loadMoreJob?.cancel()
        _state.update { state ->
            state.copy(
                filters = restore.copy(visibility = LocalMediaVisibility.VISIBLE),
                viewMode = GalleryViewMode.TIMELINE,
                entries = emptyList(),
                totalCount = 0,
                hasMore = false,
                isLoading = true,
                selectionMode = false,
                selectedIds = emptySet(),
                detailsId = null,
                viewer = null,
                player = null,
                deleteDialogIds = emptySet(),
            )
        }
        reloadLoadedWindow(reset = true)
    }

    // ---------------------------------------------------------------------------------------------
    // Selection
    // ---------------------------------------------------------------------------------------------

    fun enterSelectionMode(itemId: LocalMediaId? = null) {
        _state.update { state ->
            val selected = if (itemId != null && state.entries.any { it.item.id == itemId }) {
                state.selectedIds + itemId
            } else {
                state.selectedIds
            }
            state.copy(selectionMode = true, selectedIds = selected)
        }
    }

    fun toggleSelection(id: LocalMediaId) {
        _state.update { state ->
            if (!state.entries.any { it.item.id == id }) return@update state
            if (!state.selectionMode) {
                state.copy(selectionMode = true, selectedIds = setOf(id))
            } else {
                val next = if (id in state.selectedIds) state.selectedIds - id else state.selectedIds + id
                state.copy(selectedIds = next)
            }
        }
    }

    fun selectAllLoaded() {
        _state.update { state ->
            state.copy(
                selectionMode = true,
                selectedIds = state.entries.mapTo(LinkedHashSet()) { it.item.id },
            )
        }
    }

    fun exitSelectionMode() {
        _state.update { it.copy(selectionMode = false, selectedIds = emptySet(), deleteDialogIds = emptySet()) }
    }

    private fun clearSelection() {
        _state.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
    }

    // ---------------------------------------------------------------------------------------------
    // Details, viewer, player
    // ---------------------------------------------------------------------------------------------

    fun openDetails(id: LocalMediaId) {
        if (_state.value.entries.none { it.item.id == id }) return
        _state.update { it.copy(detailsId = id) }
    }

    fun closeDetails() {
        _state.update { it.copy(detailsId = null) }
    }

    fun openItem(id: LocalMediaId) {
        val state = _state.value
        val entry = state.entries.firstOrNull { it.item.id == id } ?: return
        if (state.isDeniedStatus) {
            showMessage("Media access is off. Allow access to open local files.")
            openDetails(id)
            return
        }
        if (!entry.isAccessible) {
            openDetails(id)
            return
        }
        when (entry.item.category) {
            MediaCategory.VIDEO -> {
                _state.update {
                    it.copy(
                        player = PlayerState(entry),
                        viewer = null,
                        detailsId = null,
                        deleteDialogIds = emptySet(),
                    )
                }
            }
            MediaCategory.PHOTO -> {
                val photos = state.entries.filter {
                    it.item.category == MediaCategory.PHOTO && it.isAccessible
                }
                _state.update {
                    it.copy(
                        viewer = ViewerState(entries = photos, currentId = id),
                        player = null,
                        detailsId = null,
                        deleteDialogIds = emptySet(),
                    )
                }
            }
            MediaCategory.FILE -> {
                _state.update { it.copy(detailsId = id, viewer = null, player = null) }
            }
        }
    }

    fun closeViewer() {
        _state.update { it.copy(viewer = null, detailsId = null) }
    }

    fun closePlayer() {
        _state.update { it.copy(player = null, detailsId = null) }
    }

    fun onViewerPageChanged(id: LocalMediaId) {
        _state.update { state ->
            val viewer = state.viewer ?: return@update state
            if (viewer.entries.none { it.item.id == id }) return@update state
            state.copy(viewer = viewer.copy(currentId = id))
        }
    }

    fun videoPosition(id: LocalMediaId): Long = videoPositions[id.value] ?: 0L

    fun saveVideoPosition(id: LocalMediaId, positionMs: Long) {
        videoPositions[id.value] = positionMs.coerceAtLeast(0L)
    }

    // ---------------------------------------------------------------------------------------------
    // Local actions: hide/unhide, delete, share
    // ---------------------------------------------------------------------------------------------

    fun setItemHidden(id: LocalMediaId, hidden: Boolean) {
        viewModelScope.launch {
            val updated = try {
                repository.setHidden(id, hidden)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (updated == null) {
                showMessage("This item could not be updated.")
                return@launch
            }
            _state.update { state ->
                val viewerAffected = hidden && (state.viewer?.currentId == id || state.player?.entry?.item?.id == id)
                state.copy(
                    selectedIds = state.selectedIds - id,
                    detailsId = if (hidden) state.detailsId.takeUnless { it == id } else state.detailsId,
                    viewer = if (viewerAffected) null else state.viewer,
                    player = if (viewerAffected) null else state.player,
                )
            }
            showMessage(
                if (hidden) {
                    "Hidden. Your local file and any Telegram backup are unchanged."
                } else {
                    "Unhidden. Your local file and any Telegram backup are unchanged."
                },
            )
        }
    }

    fun hideSelected(unhide: Boolean) {
        val targets = _state.value.selectedIds.toList()
        if (targets.isEmpty()) return
        viewModelScope.launch {
            var updated = 0
            for (id in targets) {
                val result = try {
                    repository.setHidden(id, !unhide)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (result != null) updated++
            }
            _state.update { state ->
                state.copy(
                    selectionMode = false,
                    selectedIds = emptySet(),
                    detailsId = null,
                    viewer = null,
                    player = null,
                )
            }
            if (updated == 0) {
                showMessage("The selected items could not be updated.")
            } else if (unhide) {
                showMessage("Unhid $updated local item(s). Your files are unchanged.")
            } else {
                showMessage("Hid $updated local item(s). Your local files and any Telegram backups are unchanged.")
            }
        }
    }

    fun openDeleteDialog() {
        val state = _state.value
        if (state.selectedIds.isEmpty() || state.selectedEntries.isEmpty()) return
        if (state.isDeniedStatus) {
            showMessage("Media access is off. Allow access to delete local files.")
            return
        }
        _state.update { it.copy(deleteDialogIds = state.selectedIds) }
    }

    fun requestDeleteItem(id: LocalMediaId) {
        val state = _state.value
        if (state.entries.none { it.item.id == id }) return
        if (state.isDeniedStatus) {
            showMessage("Media access is off. Allow access to delete local files.")
            return
        }
        _state.update { it.copy(detailsId = null, deleteDialogIds = setOf(id)) }
    }

    fun cancelDeleteDialog() {
        _state.update { it.copy(deleteDialogIds = emptySet()) }
    }

    fun confirmDelete() {
        val state = _state.value
        if (!state.deleteDialogVisible) return
        val items = state.deleteTargets.map { it.item }
        _state.update { it.copy(deleteDialogIds = emptySet()) }
        if (items.isEmpty() || deleteInProgress) return
        deleteInProgress = true
        viewModelScope.launch {
            try {
                val outcome = deleteCoordinator.delete(items)
                handleDeleteOutcome(outcome)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showMessage("The selected items could not be deleted. Nothing was removed.")
            } finally {
                deleteInProgress = false
            }
        }
    }

    fun onOsDeleteResult(confirmed: Boolean) {
        val operationId = pendingOsOperationId
        if (operationId == null) {
            // Result arrived after process recreation; reconcile from the platform source instead.
            runDiscovery()
            return
        }
        if (deleteInProgress) return
        deleteInProgress = true
        viewModelScope.launch {
            try {
                val outcome = deleteCoordinator.completeConfirmation(operationId, confirmed)
                handleDeleteOutcome(outcome)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                pendingOsOperationId = null
                showMessage("The deletion result could not be confirmed. Refreshing local media.")
                runDiscovery()
            } finally {
                deleteInProgress = false
            }
        }
    }

    private suspend fun handleDeleteOutcome(outcome: LocalDeleteCoordinator.Outcome) {
        when (outcome) {
            is LocalDeleteCoordinator.Outcome.Finished -> {
                pendingOsOperationId = null
                val deleted = outcome.deleted
                _state.update { state ->
                    val detailsAffected = state.detailsId != null && state.detailsId in deleted
                    val viewerAffected = state.viewer?.currentId in deleted
                    val playerAffected = state.player?.entry?.item?.id in deleted
                    state.copy(
                        selectionMode = false,
                        selectedIds = emptySet(),
                        detailsId = if (detailsAffected) null else state.detailsId,
                        viewer = if (viewerAffected) null else state.viewer,
                        player = if (playerAffected) null else state.player,
                    )
                }
                showMessage(
                    GalleryFormatting.deleteResultMessage(
                        deleted = outcome.deleted.size,
                        cancelled = outcome.cancelled.size,
                        failed = outcome.failed.size,
                    ),
                )
                if (outcome.deleted.isEmpty() && outcome.cancelled.isEmpty() && outcome.failed.isNotEmpty()) {
                    // Keep catalogue untouched; snapshot refresh is triggered by repository changes.
                }
            }
            is LocalDeleteCoordinator.Outcome.ConfirmationRequired -> {
                pendingOsOperationId = outcome.operationId
                _state.update { state ->
                    state.copy(selectionMode = false, selectedIds = emptySet())
                }
                eventChannel.trySend(
                    GalleryEvent.LaunchOsDeleteConfirmation(
                        operationId = outcome.operationId,
                        intentSender = outcome.intentSender,
                    ),
                )
            }
            LocalDeleteCoordinator.Outcome.NoPendingOperation -> {
                pendingOsOperationId = null
                runDiscovery()
                showMessage("Local media was refreshed.")
            }
        }
    }

    fun shareSelected() {
        val state = _state.value
        if (state.isDeniedStatus) {
            showMessage("Media access is off. Allow access to share local files.")
            return
        }
        val selected = state.selectedEntries
        if (selected.isEmpty()) return
        val items = selected.map { it.item }
        when (val built = shareService.buildShareIntent(items)) {
            is AndroidShareService.BuildResult.Unavailable -> {
                showMessage("The selected items are not available to share. Their files may be missing or inaccessible.")
            }
            is AndroidShareService.BuildResult.Ready -> {
                when (shareService.launch(built.chooser)) {
                    AndroidShareService.LaunchResult.Launched -> {
                        clearSelection()
                        if (built.uriCount < items.size) {
                            showMessage("Sharing ${built.uriCount} of ${items.size} items. Unavailable items were skipped.")
                        }
                    }
                    AndroidShareService.LaunchResult.NoHandler -> {
                        showMessage("No app is available to share these items.")
                    }
                    AndroidShareService.LaunchResult.Failed -> {
                        showMessage("The selected items could not be shared.")
                    }
                }
            }
        }
    }

    fun shareItem(id: LocalMediaId) {
        val state = _state.value
        if (state.isDeniedStatus) {
            showMessage("Media access is off. Allow access to share local files.")
            return
        }
        val entry = state.entries.firstOrNull { it.item.id == id } ?: return
        when (val built = shareService.buildShareIntent(listOf(entry.item))) {
            is AndroidShareService.BuildResult.Unavailable -> {
                showMessage("This item is not available to share. Its file may be missing or inaccessible.")
            }
            is AndroidShareService.BuildResult.Ready -> {
                when (shareService.launch(built.chooser)) {
                    AndroidShareService.LaunchResult.Launched -> Unit
                    AndroidShareService.LaunchResult.NoHandler -> {
                        showMessage("No app is available to share this item.")
                    }
                    AndroidShareService.LaunchResult.Failed -> {
                        showMessage("This item could not be shared.")
                    }
                }
            }
        }
    }

    fun dismissMessage(id: Long) {
        _state.update { state -> if (state.message?.id == id) state.copy(message = null) else state }
    }

    private fun showMessage(text: String) {
        val message = UiMessage(id = ++messageCounter, text = text)
        _state.update { it.copy(message = message) }
    }

    companion object {
        private const val MAX_SEARCH_LENGTH = 200

        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                GalleryViewModel(
                    repository = container.localMediaRepository,
                    mediaSource = container.mediaStoreSource,
                    permissionInspector = container.mediaPermissionInspector,
                    preferences = container.uiPreferences,
                    deleteCoordinator = container.localDeleteCoordinator,
                    shareService = container.shareService,
                    clock = container.timeProvider,
                    autoBackupIngestionService = container.autoBackupIngestionService,
                    requestQueuePump = { container.backupWorkScheduler.requestImmediatePump() },
                )
            }
        }
    }
}
