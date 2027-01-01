package com.fcg.app.ui.local

import com.fcg.app.platform.PermissionUiStatus
import com.fcg.app.testItem
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalBackupRelation
import com.fcg.core.model.LocalMediaSort
import com.fcg.core.model.LocalMediaVisibility
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaPermissionState
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

class GalleryUiStateTest {
    @Test
    fun adaptiveLayoutFollowsApprovedBreakpointsAndDensity() {
        // P2.4 §5.6: explicit levels map 1:1 to 2–6 columns.
        assertThat(GalleryLayout.columnsFor(360, GridDensity.LEVEL_2)).isEqualTo(2)
        assertThat(GalleryLayout.columnsFor(360, GridDensity.LEVEL_3)).isEqualTo(3)
        assertThat(GalleryLayout.columnsFor(360, GridDensity.LEVEL_4)).isEqualTo(4)
        assertThat(GalleryLayout.columnsFor(360, GridDensity.LEVEL_5)).isEqualTo(5)
        assertThat(GalleryLayout.columnsFor(360, GridDensity.LEVEL_6)).isEqualTo(6)
        // AUTO defaults by width: <600 → 4, 600–839 → 5, ≥840 → 6.
        assertThat(GalleryLayout.columnsFor(360, GridDensity.AUTO)).isEqualTo(4)
        assertThat(GalleryLayout.columnsFor(599, GridDensity.AUTO)).isEqualTo(4)
        assertThat(GalleryLayout.columnsFor(600, GridDensity.AUTO)).isEqualTo(5)
        assertThat(GalleryLayout.columnsFor(839, GridDensity.AUTO)).isEqualTo(5)
        assertThat(GalleryLayout.columnsFor(840, GridDensity.AUTO)).isEqualTo(6)
        // Adaptive headers: day headers at levels 2–4, month-only at 5–6.
        assertThat(GalleryLayout.useDayHeaders(GridDensity.LEVEL_2)).isTrue()
        assertThat(GalleryLayout.useDayHeaders(GridDensity.LEVEL_4)).isTrue()
        assertThat(GalleryLayout.useDayHeaders(GridDensity.LEVEL_5)).isFalse()
        assertThat(GalleryLayout.useDayHeaders(GridDensity.LEVEL_6)).isFalse()
        assertThat(GalleryLayout.isExpandedWidth(599)).isFalse()
        assertThat(GalleryLayout.isExpandedWidth(600)).isTrue()
    }

    @Test
    fun placeholderPolicyDistinguishesPermissionPartialEmptyFilteredHiddenAndErrors() {
        fun resolve(
            visibility: LocalMediaVisibility = LocalMediaVisibility.VISIBLE,
            status: PermissionUiStatus = PermissionUiStatus.FULL,
            count: Int = 0,
            loading: Boolean = false,
            scanning: Boolean = false,
            failed: Boolean = false,
            failures: Int = 0,
            filtered: Boolean = false,
        ) = GalleryPlaceholderPolicy.resolve(
            visibility = visibility,
            permissionStatus = status,
            itemCount = count,
            isLoading = loading,
            isScanning = scanning,
            discoveryFailed = failed,
            discoveryFailures = failures,
            filtersActive = filtered,
        )

        assertThat(resolve(count = 3, status = PermissionUiStatus.DENIED_INITIAL)).isEqualTo(GalleryPlaceholder.None)
        assertThat(resolve(loading = true)).isEqualTo(GalleryPlaceholder.Loading)
        assertThat(resolve(loading = true, status = PermissionUiStatus.DENIED_INITIAL))
            .isEqualTo(GalleryPlaceholder.PermissionRequired(PermissionUiStatus.DENIED_INITIAL))
        assertThat(resolve(loading = true, status = PermissionUiStatus.UNKNOWN))
            .isEqualTo(GalleryPlaceholder.PermissionRequired(PermissionUiStatus.UNKNOWN))
        assertThat(resolve(loading = true, status = PermissionUiStatus.PARTIAL))
            .isEqualTo(GalleryPlaceholder.Loading)
        assertThat(resolve(visibility = LocalMediaVisibility.HIDDEN, loading = true))
            .isEqualTo(GalleryPlaceholder.Loading)
        assertThat(resolve(visibility = LocalMediaVisibility.HIDDEN)).isEqualTo(GalleryPlaceholder.HiddenEmpty)
        assertThat(resolve(status = PermissionUiStatus.DENIED_INITIAL))
            .isEqualTo(GalleryPlaceholder.PermissionRequired(PermissionUiStatus.DENIED_INITIAL))
        assertThat(resolve(status = PermissionUiStatus.DENIED_REQUESTABLE))
            .isEqualTo(GalleryPlaceholder.PermissionRequired(PermissionUiStatus.DENIED_REQUESTABLE))
        assertThat(resolve(status = PermissionUiStatus.DENIED_PERMANENT))
            .isEqualTo(GalleryPlaceholder.PermissionRequired(PermissionUiStatus.DENIED_PERMANENT))
        assertThat(resolve(status = PermissionUiStatus.UNKNOWN))
            .isEqualTo(GalleryPlaceholder.PermissionRequired(PermissionUiStatus.UNKNOWN))
        assertThat(resolve(status = PermissionUiStatus.PARTIAL)).isEqualTo(GalleryPlaceholder.PartialEmpty)
        assertThat(resolve(status = PermissionUiStatus.PARTIAL, scanning = true))
            .isEqualTo(GalleryPlaceholder.Loading)
        assertThat(resolve(failed = true, failures = 2)).isEqualTo(GalleryPlaceholder.ScanFailed(2))
        assertThat(resolve(scanning = true)).isEqualTo(GalleryPlaceholder.Loading)
        assertThat(resolve(failures = 1)).isEqualTo(GalleryPlaceholder.ScanFailed(1))
        assertThat(resolve(filtered = true)).isEqualTo(GalleryPlaceholder.FilteredEmpty)
        assertThat(resolve(filtered = false)).isEqualTo(GalleryPlaceholder.EmptyFull)
    }

    @Test
    fun dateGroupingUsesEffectiveDateAndPlacesUnknownSectionLast() {
        val captureItem = testItem("a", "a.jpg", capture = 1_700_000_000_000L, modified = 1_600_000_000_000L)
        val modifiedItem = testItem("b", "b.jpg", capture = null, modified = 1_700_000_000_000L)
        val unknownItem = testItem("c", "c.jpg", capture = null, modified = null)
        val entries = listOf(
            LocalMediaEntryUi(captureItem, LocalBackupRelation.NOT_BACKED_UP),
            LocalMediaEntryUi(unknownItem, LocalBackupRelation.NOT_BACKED_UP),
            LocalMediaEntryUi(modifiedItem, LocalBackupRelation.BACKED_UP),
        )
        val zone = ZoneOffset.UTC
        val today = LocalDate.of(2023, 11, 14)
        val rows = GalleryDateGrouping.rows(entries, LocalMediaSort.NEWEST_FIRST, zone, today, Locale.US)
        val headers = rows.filterIsInstance<GalleryGridRow.Header>()
        assertThat(headers.map { it.label }).containsExactly("Today", "Date unknown").inOrder()
        assertThat(headers[0].count).isEqualTo(2)
        assertThat(headers[1].isUnknownDate).isTrue()
        assertThat(rows.filterIsInstance<GalleryGridRow.Media>().map { it.entry.item.id.value })
            .containsExactly("a", "b", "c").inOrder()

        val nameRows = GalleryDateGrouping.rows(entries, LocalMediaSort.NAME_ASC, zone, today, Locale.US)
        assertThat(nameRows.filterIsInstance<GalleryGridRow.Header>()).isEmpty()
        assertThat(nameRows).hasSize(3)
    }

    @Test
    fun dateLabelsHandleTodayYesterdayAndUnknown() {
        val today = LocalDate.of(2026, 12, 22)
        assertThat(GalleryDateGrouping.dateLabel(today, today, Locale.US)).isEqualTo("Today")
        assertThat(GalleryDateGrouping.dateLabel(today.minusDays(1), today, Locale.US)).isEqualTo("Yesterday")
        assertThat(GalleryDateGrouping.dateLabel(null, today, Locale.US)).isEqualTo("Date unknown")
        assertThat(GalleryDateGrouping.dateLabel(today.minusDays(10), today, Locale.US))
            .isEqualTo("Dec 12, 2026")
    }

    @Test
    fun relationCopyAndFormattingAreTruthful() {
        for (relation in LocalBackupRelation.entries) {
            assertThat(RelationCopy.label(relation)).isNotEmpty()
            assertThat(RelationCopy.shortLabel(relation)).isNotEmpty()
            assertThat(RelationCopy.description(relation)).isNotEmpty()
        }
        assertThat(RelationCopy.label(LocalBackupRelation.NOT_BACKED_UP)).isEqualTo("Not backed up")
        assertThat(RelationCopy.label(LocalBackupRelation.BACKED_UP)).isEqualTo("Backed up")
        assertThat(RelationCopy.label(LocalBackupRelation.LOCAL_CHANGED)).isEqualTo("Local file changed")
        assertThat(RelationCopy.label(LocalBackupRelation.REMOTE_UNAVAILABLE)).isEqualTo("Backup unavailable")

        assertThat(GalleryFormatting.fileSize(null)).isEqualTo("Size unknown")
        assertThat(GalleryFormatting.fileSize(512)).isEqualTo("512 B")
        assertThat(GalleryFormatting.fileSize(2048)).isEqualTo("2.0 KB")
        assertThat(GalleryFormatting.fileSize(5L * 1024 * 1024)).isEqualTo("5.0 MB")
        assertThat(GalleryFormatting.duration(65_000)).isEqualTo("1:05")
        assertThat(GalleryFormatting.duration(3_665_000)).isEqualTo("1:01:05")
        assertThat(GalleryFormatting.dimensions(null, 10)).isNull()
        assertThat(GalleryFormatting.dimensions(1920, 1080)).isEqualTo("1920 × 1080")
        assertThat(GalleryFormatting.categoryLabel(MediaCategory.FILE)).isEqualTo("File")
        assertThat(GalleryFormatting.accessLabel(LocalAccessState.MISSING)).contains("no longer accessible")
        assertThat(GalleryFormatting.dateBasisLabel(testItem("x", "x.jpg", capture = 10L)))
            .isEqualTo("Taken")
        assertThat(GalleryFormatting.dateBasisLabel(testItem("x", "x.jpg", capture = null, modified = 10L)))
            .isEqualTo("Modified (capture date unknown)")
        assertThat(GalleryFormatting.dateBasisLabel(testItem("x", "x.jpg", capture = null, modified = null)))
            .isEqualTo("Unknown date")
    }

    @Test
    fun deleteResultMessagesDistinguishCancelledPartialAndSuccess() {
        assertThat(GalleryFormatting.deleteResultMessage(0, 0, 2)).isEqualTo("2 local item(s) could not be deleted. Nothing was removed.")
        assertThat(GalleryFormatting.deleteResultMessage(0, 1, 0)).isEqualTo("Deletion cancelled. Nothing was removed.")
        assertThat(GalleryFormatting.deleteResultMessage(2, 0, 0))
            .isEqualTo("Deleted 2 local item(s). Any Telegram backup is unchanged.")
        val partial = GalleryFormatting.deleteResultMessage(1, 1, 1)
        assertThat(partial).contains("Deleted 1 local item(s).")
        assertThat(partial).contains("1 cancelled.")
        assertThat(partial).contains("1 failed.")
        assertThat(partial).contains("Any Telegram backup is unchanged.")
    }

    @Test
    fun dateFilterPresetsMapToExpectedDaysBack() {
        assertThat(DateFilterPreset.ANY.daysBack).isNull()
        assertThat(DateFilterPreset.LAST_7_DAYS.daysBack).isEqualTo(7)
        assertThat(DateFilterPreset.LAST_30_DAYS.daysBack).isEqualTo(30)
        assertThat(DateFilterPreset.LAST_12_MONTHS.daysBack).isEqualTo(365)
        assertThat(DateFilterPreset.UNKNOWN_DATE.daysBack).isNull()
    }

    @Test
    fun galleryStateDerivedPropertiesReflectFiltersAndSelection() {
        val itemA = testItem("a", "a.jpg")
        val itemB = testItem("b", "b.jpg")
        val entries = listOf(
            LocalMediaEntryUi(itemA, LocalBackupRelation.BACKED_UP),
            LocalMediaEntryUi(itemB, LocalBackupRelation.NOT_BACKED_UP),
        )
        val state = GalleryUiState(
            permissionStatus = PermissionUiStatus.FULL,
            permissionSnapshot = snapshotFor(MediaPermissionState.FULL),
            entries = entries,
            totalCount = 2,
            isLoadedOnce = true,
            isLoading = false,
            filters = GalleryFilters(category = MediaCategory.PHOTO, search = "a"),
            selectedIds = setOf(itemA.id),
            detailsId = itemB.id,
            deleteDialogIds = setOf(itemA.id),
        )
        assertThat(state.isDeniedStatus).isFalse()
        assertThat(state.isHiddenMode).isFalse()
        assertThat(state.detailsEntry?.item?.id).isEqualTo(itemB.id)
        assertThat(state.selectedEntries.map { it.item.id }).containsExactly(itemA.id)
        assertThat(state.deleteTargets.map { it.item.id }).containsExactly(itemA.id)
        assertThat(state.deleteDialogVisible).isTrue()
        assertThat(state.filters.hasActiveFilters).isTrue()
        assertThat(state.placeholder).isEqualTo(GalleryPlaceholder.None)

        val denied = state.copy(permissionStatus = PermissionUiStatus.DENIED_PERMANENT)
        assertThat(denied.isDeniedStatus).isTrue()
    }

    private fun snapshotFor(state: MediaPermissionState) = com.fcg.core.model.MediaPermissionSnapshot(
        state = state,
        availableCategories = setOf(MediaCategory.PHOTO, MediaCategory.VIDEO),
        observedAtMillis = 0L,
    )
}
