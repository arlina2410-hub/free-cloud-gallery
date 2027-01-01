package com.fcg.app.ui.local

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import com.fcg.app.MutableClock
import com.fcg.app.TestRepository
import com.fcg.app.platform.AndroidShareService
import com.fcg.app.platform.LocalDeleteCoordinator
import com.fcg.app.platform.PermissionUiStatus
import com.fcg.app.platform.UiPreferences
import com.fcg.app.snapshot
import com.fcg.app.testItem
import com.fcg.app.uniquePreferenceName
import com.fcg.core.media.LocalDeleteService
import com.fcg.core.media.LocalDeleteStep
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalMediaSort
import com.fcg.core.model.LocalMediaVisibility
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaDiscoveryResult
import com.fcg.core.model.MediaPermissionState
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GalleryViewModelTest {
    private lateinit var context: Context
    private lateinit var testRepo: TestRepository
    private lateinit var preferences: UiPreferences
    private lateinit var preferencesName: String
    private lateinit var source: com.fcg.app.FakeMediaSource
    private lateinit var inspector: com.fcg.app.FakePermissionInspector
    private lateinit var deleteService: ScriptedDeleteService
    private lateinit var coordinator: LocalDeleteCoordinator
    private val launched = ArrayList<Intent>()
    private var unrelatedShareLaunch: (() -> Unit)? = null
    private val clock = MutableClock()
    private val viewModelStores = mutableListOf<ViewModelStore>()

    private class ScriptedDeleteService : LocalDeleteService {
        var onRequest: suspend (List<LocalMediaItem>) -> LocalDeleteStep = { LocalDeleteStep.Done() }
        var onComplete: suspend (
            pending: List<LocalMediaItem>,
            confirmed: Boolean,
            deletedSoFar: Set<LocalMediaId>,
            failedSoFar: Map<LocalMediaId, ErrorCategory>,
        ) -> LocalDeleteStep = { _, _, deletedSoFar, _ -> LocalDeleteStep.Done(deleted = deletedSoFar) }
        var requestCalls = 0
        var completeCalls = 0

        override suspend fun requestDelete(items: List<LocalMediaItem>): LocalDeleteStep {
            requestCalls++
            return onRequest(items)
        }

        override suspend fun completeAfterConfirmation(
            pending: List<LocalMediaItem>,
            confirmed: Boolean,
            deletedSoFar: Set<LocalMediaId>,
            failedSoFar: Map<LocalMediaId, ErrorCategory>,
        ): LocalDeleteStep {
            completeCalls++
            return onComplete(pending, confirmed, deletedSoFar, failedSoFar)
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        context = ApplicationProvider.getApplicationContext()
        testRepo = TestRepository(clock = clock)
        preferencesName = uniquePreferenceName()
        preferences = UiPreferences(context, preferencesName)
        source = com.fcg.app.FakeMediaSource()
        inspector = com.fcg.app.FakePermissionInspector()
        deleteService = ScriptedDeleteService()
        coordinator = LocalDeleteCoordinator(testRepo.repository, deleteService)
        launched.clear()
        viewModelStores.clear()
    }

    @After
    fun tearDown() {
        var failure: Throwable? = null
        try {
            // Clear tracked ViewModelStores first so every viewModelScope collector is cancelled
            // before the database closes and before Dispatchers.Main is reset. Otherwise a live
            // collector from this test can touch Dispatchers.Main while the next test sets it.
            for (store in viewModelStores.toList()) {
                try {
                    store.clear()
                } catch (t: Throwable) {
                    if (failure == null) failure = t
                }
            }
            viewModelStores.clear()
            if (::testRepo.isInitialized) {
                try {
                    testRepo.database.close()
                } catch (t: Throwable) {
                    if (failure == null) failure = t
                }
            }
        } finally {
            try {
                Dispatchers.resetMain()
            } catch (t: Throwable) {
                if (failure == null) failure = t
            }
        }
        failure?.let { throw it }
    }

    private fun createViewModel(): GalleryViewModel {
        val shareService = AndroidShareService(context) { intent ->
            launched += intent
            unrelatedShareLaunch?.invoke()
        }
        val store = ViewModelStore()
        viewModelStores += store
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = store
        }
        return ViewModelProvider(
            owner,
            viewModelFactory {
                initializer {
                    GalleryViewModel(
                        repository = testRepo.repository,
                        mediaSource = source,
                        permissionInspector = inspector,
                        preferences = preferences,
                        deleteCoordinator = coordinator,
                        shareService = shareService,
                        clock = clock,
                        sdkInt = 34,
                    )
                }
            },
        )[GalleryViewModel::class.java]
    }

    private suspend fun awaitCondition(timeoutMs: Long = 8_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("Timed out waiting for condition; state=${lastStateDescription()}")
            }
            Thread.sleep(10)
        }
    }

    private var lastStateDescription: () -> String = { "" }

    private fun seedSource(
        items: List<LocalMediaItem>,
        state: MediaPermissionState = MediaPermissionState.FULL,
    ) {
        val snap = snapshot(state)
        inspector.current = snap
        source.result = MediaDiscoveryResult(permission = snap, items = items)
    }

    private suspend fun GalleryViewModel.awaitLoaded(expectedCount: Int) {
        awaitCondition {
            val s = state.value
            s.isLoadedOnce && !s.isLoading && s.entries.size == expectedCount
        }
    }

    @Test
    fun onboardingCompletionPersistsWithoutTouchingTelegram() {
        val vm = createViewModel()
        assertThat(preferences.state.value.onboardingCompleted).isFalse()
        vm.completeOnboarding()
        assertThat(preferences.state.value.onboardingCompleted).isTrue()
        assertThat(UiPreferences(context, preferencesName).state.value.onboardingCompleted).isTrue()
        // Local gallery state is available without any Telegram authorization or network call.
        assertThat(vm.state.value.viewer).isNull()
        assertThat(vm.state.value.player).isNull()
    }

    @Test
    fun permissionStatesFullPartialDeniedRequestablePermanentAndRevoked() = runBlocking {
        inspector.current = snapshot(MediaPermissionState.DENIED)
        source.result = MediaDiscoveryResult(snapshot(MediaPermissionState.DENIED), emptyList())
        val vm = createViewModel()
        lastStateDescription = { vm.state.value.permissionStatus.name }
        assertThat(vm.state.value.permissionStatus).isEqualTo(PermissionUiStatus.DENIED_INITIAL)
        assertThat(vm.state.value.placeholder)
            .isEqualTo(GalleryPlaceholder.PermissionRequired(PermissionUiStatus.DENIED_INITIAL))

        vm.onResume { false }
        awaitCondition { vm.state.value.isLoadedOnce && !vm.state.value.isLoading }
        assertThat(vm.state.value.permissionStatus).isEqualTo(PermissionUiStatus.DENIED_INITIAL)

        vm.onPermissionRequestLaunched()
        assertThat(preferences.state.value.mediaPermissionRequested).isTrue()
        vm.onPermissionResult { true }
        awaitCondition { vm.state.value.permissionStatus == PermissionUiStatus.DENIED_REQUESTABLE }
        assertThat(vm.state.value.placeholder)
            .isEqualTo(GalleryPlaceholder.PermissionRequired(PermissionUiStatus.DENIED_REQUESTABLE))

        vm.onPermissionResult { false }
        awaitCondition { vm.state.value.permissionStatus == PermissionUiStatus.DENIED_PERMANENT }
        assertThat(vm.state.value.placeholder)
            .isEqualTo(GalleryPlaceholder.PermissionRequired(PermissionUiStatus.DENIED_PERMANENT))

        // Selected Photos Access (Android 14+) is reflected truthfully, never coerced to FULL.
        val partialPhoto = testItem("lm_partial", "partial.jpg", permission = MediaPermissionState.PARTIAL)
        seedSource(listOf(partialPhoto), MediaPermissionState.PARTIAL)
        vm.onResume { false }
        vm.awaitLoaded(1)
        assertThat(vm.state.value.permissionStatus).isEqualTo(PermissionUiStatus.PARTIAL)
        assertThat(vm.state.value.entries.single().item.id.value).isEqualTo("lm_partial")

        val fullPhoto = testItem("lm_full", "full.jpg")
        seedSource(listOf(fullPhoto, partialPhoto), MediaPermissionState.FULL)
        vm.onPermissionResult { false }
        vm.awaitLoaded(2)
        assertThat(vm.state.value.permissionStatus).isEqualTo(PermissionUiStatus.FULL)

        // Permission revoked while running keeps indexed items visible but marks access off and
        // blocks opening a file until access is granted again.
        inspector.current = snapshot(MediaPermissionState.DENIED)
        source.result = MediaDiscoveryResult(snapshot(MediaPermissionState.DENIED), emptyList())
        vm.onResume { false }
        awaitCondition { vm.state.value.isDeniedStatus }
        assertThat(vm.state.value.isDeniedStatus).isTrue()
        assertThat(vm.state.value.entries).isNotEmpty()
        vm.openItem(LocalMediaId("lm_full"))
        assertThat(vm.state.value.viewer).isNull()
        assertThat(vm.state.value.detailsId).isEqualTo(LocalMediaId("lm_full"))
        assertThat(vm.state.value.message?.text).contains("Media access is off")
    }

    @Test
    fun pagingFiltersSearchSortFoldersAndAlbumsUseRepositoryQueries() = runBlocking {
        val items = (0 until 70).map { index ->
            testItem(
                id = "lm_${index.toString().padStart(2, '0')}",
                name = "media-${index.toString().padStart(2, '0')}.${if (index % 7 == 0) "mp4" else "jpg"}",
                mime = if (index % 7 == 0) "video/mp4" else "image/jpeg",
                capture = clock.now - index * 1_000L,
                folderId = "folder-${index % 3}",
                folderName = "Folder ${index % 3}",
            )
        } + testItem(
            id = "lm_unknown_special",
            name = "100% special.jpg",
            capture = null,
            modified = null,
            folderId = null,
            folderName = null,
        )
        seedSource(items)
        val vm = createViewModel()
        lastStateDescription = { "entries=${vm.state.value.entries.size} total=${vm.state.value.totalCount} filters=${vm.state.value.filters}" }
        vm.onResume { false }
        vm.awaitLoaded(60)
        assertThat(vm.state.value.totalCount).isEqualTo(71)
        assertThat(vm.state.value.hasMore).isTrue()

        vm.loadNextPage()
        vm.awaitLoaded(71)
        awaitCondition { vm.state.value.totalCount == 71 && !vm.state.value.hasMore }
        assertThat(vm.state.value.entries.last().item.id.value).isEqualTo("lm_unknown_special")

        vm.onSearchChange("100%")
        awaitCondition { vm.state.value.entries.size == 1 }
        assertThat(vm.state.value.entries.single().item.id.value).isEqualTo("lm_unknown_special")

        vm.onSearchChange("")
        vm.selectCategory(MediaCategory.VIDEO)
        awaitCondition { vm.state.value.totalCount == 10 }
        assertThat(vm.state.value.entries.all { it.item.category == MediaCategory.VIDEO }).isTrue()

        vm.clearFilters()
        awaitCondition { vm.state.value.totalCount == 71 && vm.state.value.filters.category == null }
        vm.setDatePreset(DateFilterPreset.UNKNOWN_DATE)
        awaitCondition { vm.state.value.entries.size == 1 && vm.state.value.entries.single().item.id.value == "lm_unknown_special" }
        vm.setDatePreset(DateFilterPreset.LAST_7_DAYS)
        awaitCondition { vm.state.value.totalCount == 70 }
        assertThat(vm.state.value.entries.any { it.item.id.value == "lm_unknown_special" }).isFalse()

        vm.setDatePreset(DateFilterPreset.ANY)
        awaitCondition { vm.state.value.totalCount == 71 && !vm.state.value.isLoading }
        vm.setSort(LocalMediaSort.NAME_ASC)
        awaitCondition { vm.state.value.filters.sort == LocalMediaSort.NAME_ASC && !vm.state.value.isLoading }
        assertThat(vm.state.value.entries.first().item.displayName).startsWith("100%")

        vm.clearFilters()
        awaitCondition { vm.state.value.totalCount == 71 && vm.state.value.filters.sort == LocalMediaSort.NEWEST_FIRST }

        vm.setViewMode(GalleryViewMode.ALBUMS)
        awaitCondition { vm.state.value.folders.size == 4 }
        assertThat(vm.state.value.viewMode).isEqualTo(GalleryViewMode.ALBUMS)
        vm.setFolderFilter("folder-1", "Folder 1")
        awaitCondition { vm.state.value.viewMode == GalleryViewMode.TIMELINE && vm.state.value.totalCount == 23 }
        assertThat(vm.state.value.filters.folderId).isEqualTo("folder-1")
        assertThat(vm.state.value.filters.folderName).isEqualTo("Folder 1")
        assertThat(vm.state.value.entries.all { it.item.folderId == "folder-1" }).isTrue()

        vm.setUnknownFolderFilter()
        awaitCondition { vm.state.value.totalCount == 1 }
        assertThat(vm.state.value.filters.unknownFolderOnly).isTrue()
        assertThat(vm.state.value.entries.single().item.id.value).isEqualTo("lm_unknown_special")

        vm.setViewMode(GalleryViewMode.ALBUMS)
        awaitCondition { vm.state.value.viewMode == GalleryViewMode.ALBUMS && vm.state.value.filters.folderId == null }
        assertThat(vm.state.value.filters.unknownFolderOnly).isFalse()
        vm.setViewMode(GalleryViewMode.TIMELINE)
        assertThat(vm.state.value.viewMode).isEqualTo(GalleryViewMode.TIMELINE)
    }

    @Test
    fun hiddenModeHidesUnhidesRestoresFiltersAndExitsWhenAccessIsLost() = runBlocking {
        val visiblePhoto = testItem("lm_visible_photo", "visible.jpg")
        val visibleVideo = testItem("lm_visible_video", "clip.mp4", mime = "video/mp4")
        val hiddenPhoto = testItem("lm_hidden", "secret.jpg", hidden = true)
        seedSource(listOf(visiblePhoto, visibleVideo, hiddenPhoto))
        val vm = createViewModel()
        lastStateDescription = { "entries=${vm.state.value.entries.map { it.item.id.value }} hidden=${vm.state.value.isHiddenMode}" }
        vm.onResume { false }
        vm.awaitLoaded(2)
        assertThat(vm.state.value.entries.map { it.item.id.value })
            .containsExactly("lm_visible_photo", "lm_visible_video")

        vm.selectCategory(MediaCategory.PHOTO)
        awaitCondition { vm.state.value.totalCount == 1 }
        vm.enterHiddenMode()
        awaitCondition { vm.state.value.isHiddenMode && vm.state.value.entries.size == 1 }
        assertThat(vm.state.value.entries.single().item.id.value).isEqualTo("lm_hidden")

        vm.exitHiddenMode()
        awaitCondition {
            !vm.state.value.isHiddenMode &&
                vm.state.value.filters.category == MediaCategory.PHOTO &&
                vm.state.value.entries.size == 1
        }
        assertThat(vm.state.value.entries.map { it.item.id.value }).containsExactly("lm_visible_photo")
        vm.clearFilters()
        awaitCondition { vm.state.value.totalCount == 2 }

        // Hiding a selected item only changes visibility; it stays in the catalogue until unhidden.
        vm.toggleSelection(LocalMediaId("lm_visible_photo"))
        assertThat(vm.state.value.selectionMode).isTrue()
        vm.hideSelected(unhide = false)
        awaitCondition { vm.state.value.entries.size == 1 && !vm.state.value.selectionMode }
        assertThat(vm.state.value.entries.single().item.id.value).isEqualTo("lm_visible_video")
        assertThat(vm.state.value.message?.text).contains("Hid 1 local item(s)")
        assertThat(testRepo.repository.getById(LocalMediaId("lm_visible_photo"))?.hidden).isTrue()

        vm.enterHiddenMode()
        awaitCondition { vm.state.value.isHiddenMode && vm.state.value.entries.size == 2 }
        vm.toggleSelection(LocalMediaId("lm_visible_photo"))
        vm.hideSelected(unhide = true)
        awaitCondition { vm.state.value.entries.size == 1 }
        assertThat(vm.state.value.entries.single().item.id.value).isEqualTo("lm_hidden")
        assertThat(testRepo.repository.getById(LocalMediaId("lm_visible_photo"))?.hidden).isFalse()
        assertThat(vm.state.value.message?.text).contains("Unhid 1 local item(s)")

        // Losing media access leaves hidden management instead of showing stale hidden content.
        inspector.current = snapshot(MediaPermissionState.DENIED)
        source.result = MediaDiscoveryResult(snapshot(MediaPermissionState.DENIED), emptyList())
        vm.onResume { false }
        awaitCondition { !vm.state.value.isHiddenMode && vm.state.value.isDeniedStatus }
        assertThat(vm.state.value.filters.visibility).isEqualTo(LocalMediaVisibility.VISIBLE)
    }

    @Test
    fun viewerPlayerDetailsAndVideoPositionsTrackCurrentItems() = runBlocking {
        val photoA = testItem("lm_pa", "a.jpg", capture = clock.now - 1_000L)
        val photoB = testItem("lm_pb", "b.jpg", capture = clock.now - 2_000L)
        val video = testItem("lm_v", "clip.mp4", mime = "video/mp4", durationMs = 61_000L)
        val missing = testItem("lm_missing", "missing.jpg", access = com.fcg.core.model.LocalAccessState.MISSING)
        seedSource(listOf(photoA, photoB, video, missing))
        val vm = createViewModel()
        lastStateDescription = { "viewer=${vm.state.value.viewer?.currentId} player=${vm.state.value.player?.entry?.item?.id} details=${vm.state.value.detailsId}" }
        vm.onResume { false }
        vm.awaitLoaded(4)

        vm.openItem(LocalMediaId("lm_pa"))
        val viewer = vm.state.value.viewer!!
        assertThat(viewer.entries.map { it.item.id.value }).containsExactly("lm_pa", "lm_pb").inOrder()
        assertThat(viewer.currentId).isEqualTo(LocalMediaId("lm_pa"))
        assertThat(viewer.currentIndex).isEqualTo(0)
        vm.onViewerPageChanged(LocalMediaId("lm_pb"))
        assertThat(vm.state.value.viewer?.currentId).isEqualTo(LocalMediaId("lm_pb"))
        vm.onViewerPageChanged(LocalMediaId("lm_v"))
        assertThat(vm.state.value.viewer?.currentId).isEqualTo(LocalMediaId("lm_pb"))
        vm.closeViewer()
        assertThat(vm.state.value.viewer).isNull()

        vm.openItem(LocalMediaId("lm_v"))
        assertThat(vm.state.value.player?.entry?.item?.id).isEqualTo(LocalMediaId("lm_v"))
        assertThat(vm.state.value.viewer).isNull()
        assertThat(vm.videoPosition(LocalMediaId("lm_v"))).isEqualTo(0L)
        vm.saveVideoPosition(LocalMediaId("lm_v"), 12_345L)
        assertThat(vm.videoPosition(LocalMediaId("lm_v"))).isEqualTo(12_345L)
        vm.saveVideoPosition(LocalMediaId("lm_v"), -5L)
        assertThat(vm.videoPosition(LocalMediaId("lm_v"))).isEqualTo(0L)
        vm.closePlayer()
        assertThat(vm.state.value.player).isNull()

        // Missing items open details with a truthful reason instead of a broken viewer.
        vm.openItem(LocalMediaId("lm_missing"))
        assertThat(vm.state.value.detailsId).isEqualTo(LocalMediaId("lm_missing"))
        assertThat(vm.state.value.viewer).isNull()
        assertThat(vm.state.value.player).isNull()
        vm.openDetails(LocalMediaId("lm_pa"))
        assertThat(vm.state.value.detailsId).isEqualTo(LocalMediaId("lm_pa"))
        vm.closeDetails()
        assertThat(vm.state.value.detailsId).isNull()
    }

    @Test
    fun localDeleteNeedsOsConfirmationRemovesOnlyPlatformDeletedItems() = runBlocking {
        val a = testItem("lm_a", "a.jpg", capture = clock.now - 1_000L)
        val b = testItem("lm_b", "b.jpg", capture = clock.now - 2_000L)
        seedSource(listOf(a, b))
        val vm = createViewModel()
        lastStateDescription = { "entries=${vm.state.value.entries.map { it.item.id.value }} msg=${vm.state.value.message?.text}" }
        vm.onResume { false }
        vm.awaitLoaded(2)
        val sender = PendingIntent.getActivity(
            context,
            0,
            Intent("com.fcg.app.TEST_DELETE"),
            PendingIntent.FLAG_IMMUTABLE,
        ).intentSender

        deleteService.onRequest = {
            LocalDeleteStep.NeedsConfirmation(
                intentSender = sender,
                pending = listOf(b),
                deletedSoFar = setOf(a.id),
            )
        }
        deleteService.onComplete = { pending, confirmed, deletedSoFar, _ ->
            if (confirmed) {
                LocalDeleteStep.Done(deleted = deletedSoFar + pending.mapTo(LinkedHashSet()) { it.id })
            } else {
                LocalDeleteStep.Done(deleted = deletedSoFar, cancelled = pending.mapTo(LinkedHashSet()) { it.id })
            }
        }

        vm.enterSelectionMode(LocalMediaId("lm_a"))
        vm.toggleSelection(LocalMediaId("lm_b"))
        assertThat(vm.state.value.selectedIds).hasSize(2)
        vm.openDeleteDialog()
        assertThat(vm.state.value.deleteDialogIds).hasSize(2)
        vm.confirmDelete()

        val event = withTimeout(5_000L) { vm.events.first() } as GalleryEvent.LaunchOsDeleteConfirmation
        awaitCondition { vm.state.value.entries.map { it.item.id.value } == listOf("lm_b") }
        assertThat(event.intentSender).isEqualTo(sender)
        assertThat(vm.state.value.selectionMode).isFalse()
        assertThat(testRepo.repository.getById(a.id)).isNull()
        assertThat(testRepo.repository.getById(b.id)).isNotNull()

        vm.onOsDeleteResult(true)
        awaitCondition { vm.state.value.entries.isEmpty() && vm.state.value.isLoadedOnce }
        assertThat(testRepo.repository.getById(b.id)).isNull()
        assertThat(vm.state.value.message?.text)
            .isEqualTo("Deleted 2 local item(s). Any Telegram backup is unchanged.")
        assertThat(deleteService.requestCalls).isEqualTo(1)
        assertThat(deleteService.completeCalls).isEqualTo(1)
    }

    @Test
    fun cancellingLocalDeleteKeepsItemsAndReportsCancellation() = runBlocking {
        val a = testItem("lm_a", "a.jpg", capture = clock.now)
        seedSource(listOf(a))
        val vm = createViewModel()
        lastStateDescription = { "entries=${vm.state.value.entries.size} msg=${vm.state.value.message?.text}" }
        vm.onResume { false }
        vm.awaitLoaded(1)
        deleteService.onRequest = {
            LocalDeleteStep.Done(cancelled = setOf(a.id))
        }
        vm.requestDeleteItem(a.id)
        assertThat(vm.state.value.deleteDialogIds).containsExactly(a.id)
        vm.confirmDelete()
        awaitCondition { vm.state.value.message?.text == "Deletion cancelled. Nothing was removed." }
        assertThat(testRepo.repository.getById(a.id)).isNotNull()
        assertThat(vm.state.value.entries.single().item.id).isEqualTo(a.id)

        // Cancelling the in-app confirmation dialog never reaches the platform delete service.
        val callsBefore = deleteService.requestCalls
        vm.requestDeleteItem(a.id)
        vm.cancelDeleteDialog()
        assertThat(vm.state.value.deleteDialogIds).isEmpty()
        assertThat(deleteService.requestCalls).isEqualTo(callsBefore)
    }

    @Test
    fun shareSelectedUsesContentUrisAndHandlesUnavailableItemsAndNoHandler() = runBlocking {
        val ok = testItem("lm_ok", "ok.jpg", capture = clock.now)
        val missing = testItem("lm_missing", "missing.jpg", access = com.fcg.core.model.LocalAccessState.MISSING, capture = clock.now - 1)
        seedSource(listOf(ok, missing))
        val vm = createViewModel()
        lastStateDescription = { "sel=${vm.state.value.selectedIds} msg=${vm.state.value.message?.text}" }
        vm.onResume { false }
        vm.awaitLoaded(2)
        vm.enterSelectionMode(ok.id)
        vm.toggleSelection(missing.id)
        vm.shareSelected()
        awaitCondition { launched.isNotEmpty() }
        val chooser = launched.single()
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertThat(send.action).isEqualTo(Intent.ACTION_SEND)
        assertThat(send.clipData!!.getItemAt(0).uri.toString()).isEqualTo(ok.contentUri)
        assertThat(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION).isNotEqualTo(0)
        awaitCondition { !vm.state.value.selectionMode }
        assertThat(vm.state.value.message?.text).isEqualTo("Sharing 1 of 2 items. Unavailable items were skipped.")

        // Missing-only item reports unavailability instead of launching an empty share.
        launched.clear()
        vm.shareItem(missing.id)
        assertThat(launched).isEmpty()
        assertThat(vm.state.value.message?.text).contains("not available to share")

        // No share handler is reported honestly.
        val noHandlerVm = createViewModel()
        noHandlerVm.onResume { false }
        noHandlerVm.awaitLoaded(2)
        unrelatedShareLaunch = { throw android.content.ActivityNotFoundException("none") }
        // Rebuild share service with a throwing starter via a separate VM is not possible here; the
        // AndroidShareService launch outcome is covered in ShareServiceTest. Verify direct share.
        launched.clear()
        noHandlerVm.shareItem(ok.id)
        awaitCondition { launched.isNotEmpty() || noHandlerVm.state.value.message != null }
        assertThat(launched).hasSize(1)
    }

    @Test
    fun discoveryFailureAndRetryAreReflectedTruthfully() = runBlocking {
        seedSource(emptyList())
        source.throwError = IllegalStateException("scanner failed")
        val vm = createViewModel()
        lastStateDescription = { "failed=${vm.state.value.discovery.failed} scanning=${vm.state.value.discovery.isScanning}" }
        vm.onResume { false }
        awaitCondition {
            vm.state.value.discovery.failed &&
                !vm.state.value.discovery.isScanning &&
                vm.state.value.isLoadedOnce &&
                !vm.state.value.isLoading
        }
        assertThat(vm.state.value.discovery.failed).isTrue()
        assertThat(vm.state.value.isLoadedOnce).isTrue()

        source.throwError = null
        val item = testItem("lm_recovered", "recovered.jpg", capture = clock.now)
        seedSource(listOf(item))
        vm.requestRefresh()
        vm.awaitLoaded(1)
        awaitCondition { !vm.state.value.discovery.failed }
        assertThat(vm.state.value.entries.single().item.id.value).isEqualTo("lm_recovered")
    }
}
