package com.fcg.app.ui.local

import com.fcg.app.platform.PermissionUiStatus
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalBackupRelation
import com.fcg.core.model.LocalFolderSummary
import com.fcg.core.model.LocalMediaEntry
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalMediaSort
import com.fcg.core.model.LocalMediaVisibility
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaPermissionSnapshot
import com.fcg.core.model.MediaPermissionState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class GalleryViewMode { TIMELINE, ALBUMS }

/** Date-filter presets over the effective gallery date (capture date, else modified date). */
enum class DateFilterPreset(val daysBack: Int?) {
    ANY(null),
    LAST_7_DAYS(7),
    LAST_30_DAYS(30),
    LAST_12_MONTHS(365),
    UNKNOWN_DATE(null),
}

object GalleryLayout {
    /**
     * Column levels (P2.4 §5.6): [com.fcg.app.platform.GridDensity.AUTO] resolves columns from
     * window width (< 600 dp → 4, 600–839 → 5, ≥ 840 → 6); explicit levels map 1:1 to 2–6 columns.
     */
    fun columnsFor(widthDp: Int, level: com.fcg.app.platform.GridDensity): Int = when (level) {
        com.fcg.app.platform.GridDensity.LEVEL_2 -> 2
        com.fcg.app.platform.GridDensity.LEVEL_3 -> 3
        com.fcg.app.platform.GridDensity.LEVEL_4 -> 4
        com.fcg.app.platform.GridDensity.LEVEL_5 -> 5
        com.fcg.app.platform.GridDensity.LEVEL_6 -> 6
        com.fcg.app.platform.GridDensity.STANDARD -> autoColumns(widthDp)
        com.fcg.app.platform.GridDensity.COMPACT -> autoColumns(widthDp) + 1
        com.fcg.app.platform.GridDensity.AUTO -> autoColumns(widthDp)
    }

    private fun autoColumns(widthDp: Int): Int = when {
        widthDp < 600 -> 4
        widthDp < 840 -> 5
        else -> 6
    }

    /**
     * Adaptive headers (P2.4 §5.6): levels 2–4 show sticky day headers with a serif month
     * divider; levels 5–6 show month-only headers.
     */
    fun useDayHeaders(level: com.fcg.app.platform.GridDensity): Boolean = when (level) {
        com.fcg.app.platform.GridDensity.LEVEL_5, com.fcg.app.platform.GridDensity.LEVEL_6 -> false
        else -> true
    }

    fun isExpandedWidth(widthDp: Int): Boolean = widthDp >= 600
}

data class GalleryFilters(
    val category: MediaCategory? = null,
    val folderId: String? = null,
    val folderName: String? = null,
    val unknownFolderOnly: Boolean = false,
    val datePreset: DateFilterPreset = DateFilterPreset.ANY,
    val search: String = "",
    val sort: LocalMediaSort = LocalMediaSort.NEWEST_FIRST,
    val visibility: LocalMediaVisibility = LocalMediaVisibility.VISIBLE,
) {
    val hasActiveFilters: Boolean
        get() = category != null || folderId != null || unknownFolderOnly ||
            datePreset != DateFilterPreset.ANY || search.isNotBlank() ||
            sort != LocalMediaSort.NEWEST_FIRST
}

data class DiscoveryState(
    val isScanning: Boolean = false,
    val failures: Int = 0,
    val failed: Boolean = false,
)

data class LocalMediaEntryUi(
    val item: LocalMediaItem,
    val relation: LocalBackupRelation,
) {
    val isAccessible: Boolean get() = item.accessState == LocalAccessState.ACCESSIBLE
    val isStaleOrMissing: Boolean get() = item.accessState != LocalAccessState.ACCESSIBLE
}

data class ViewerState(
    val entries: List<LocalMediaEntryUi>,
    val currentId: LocalMediaId,
) {
    val currentIndex: Int
        get() = entries.indexOfFirst { it.item.id == currentId }.coerceAtLeast(0)
    val current: LocalMediaEntryUi?
        get() = entries.firstOrNull { it.item.id == currentId } ?: entries.getOrNull(currentIndex)
}

data class PlayerState(
    val entry: LocalMediaEntryUi,
)

data class UiMessage(val id: Long, val text: String)

sealed interface GalleryPlaceholder {
    data object None : GalleryPlaceholder
    data object Loading : GalleryPlaceholder
    data class PermissionRequired(val status: PermissionUiStatus) : GalleryPlaceholder
    data object PartialEmpty : GalleryPlaceholder
    data object EmptyFull : GalleryPlaceholder
    data object FilteredEmpty : GalleryPlaceholder
    data object HiddenEmpty : GalleryPlaceholder
    data class ScanFailed(val failures: Int) : GalleryPlaceholder
}

object GalleryPlaceholderPolicy {
    fun resolve(
        visibility: LocalMediaVisibility,
        permissionStatus: PermissionUiStatus,
        itemCount: Int,
        isLoading: Boolean,
        isScanning: Boolean,
        discoveryFailed: Boolean,
        discoveryFailures: Int,
        filtersActive: Boolean,
    ): GalleryPlaceholder {
        if (itemCount > 0) return GalleryPlaceholder.None
        if (visibility == LocalMediaVisibility.HIDDEN) {
            return if (isLoading) GalleryPlaceholder.Loading else GalleryPlaceholder.HiddenEmpty
        }
        when (permissionStatus) {
            PermissionUiStatus.DENIED_INITIAL,
            PermissionUiStatus.DENIED_REQUESTABLE,
            PermissionUiStatus.DENIED_PERMANENT,
            PermissionUiStatus.UNKNOWN,
            -> return GalleryPlaceholder.PermissionRequired(permissionStatus)
            PermissionUiStatus.PARTIAL -> {
                return if (isLoading || isScanning) GalleryPlaceholder.Loading else GalleryPlaceholder.PartialEmpty
            }
            PermissionUiStatus.FULL -> Unit
        }
        if (isLoading) return GalleryPlaceholder.Loading
        if (discoveryFailed) return GalleryPlaceholder.ScanFailed(discoveryFailures)
        if (isScanning) return GalleryPlaceholder.Loading
        if (discoveryFailures > 0) return GalleryPlaceholder.ScanFailed(discoveryFailures)
        return if (filtersActive) GalleryPlaceholder.FilteredEmpty else GalleryPlaceholder.EmptyFull
    }
}

data class GalleryUiState(
    val permissionSnapshot: MediaPermissionSnapshot = MediaPermissionSnapshot(
        state = MediaPermissionState.UNKNOWN,
        availableCategories = emptySet(),
        observedAtMillis = 0L,
    ),
    val permissionStatus: PermissionUiStatus = PermissionUiStatus.UNKNOWN,
    val discovery: DiscoveryState = DiscoveryState(),
    val filters: GalleryFilters = GalleryFilters(),
    val viewMode: GalleryViewMode = GalleryViewMode.TIMELINE,
    val entries: List<LocalMediaEntryUi> = emptyList(),
    val totalCount: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val isLoadedOnce: Boolean = false,
    val folders: List<LocalFolderSummary> = emptyList(),
    val selectionMode: Boolean = false,
    val selectedIds: Set<LocalMediaId> = emptySet(),
    val detailsId: LocalMediaId? = null,
    val viewer: ViewerState? = null,
    val player: PlayerState? = null,
    val deleteDialogIds: Set<LocalMediaId> = emptySet(),
    val message: UiMessage? = null,
) {
    val deleteDialogVisible: Boolean get() = deleteDialogIds.isNotEmpty()
    val isHiddenMode: Boolean get() = filters.visibility == LocalMediaVisibility.HIDDEN
    val detailsEntry: LocalMediaEntryUi?
        get() = entries.firstOrNull { it.item.id == detailsId }
    val selectedEntries: List<LocalMediaEntryUi>
        get() = entries.filter { it.item.id in selectedIds }
    val deleteTargets: List<LocalMediaEntryUi>
        get() = entries.filter { it.item.id in deleteDialogIds }
    val placeholder: GalleryPlaceholder
        get() = GalleryPlaceholderPolicy.resolve(
            visibility = filters.visibility,
            permissionStatus = permissionStatus,
            itemCount = entries.size,
            isLoading = isLoading,
            isScanning = discovery.isScanning,
            discoveryFailed = discovery.failed,
            discoveryFailures = discovery.failures,
            filtersActive = filters.hasActiveFilters,
        )
    val isDeniedStatus: Boolean
        get() = permissionStatus == PermissionUiStatus.DENIED_INITIAL ||
            permissionStatus == PermissionUiStatus.DENIED_REQUESTABLE ||
            permissionStatus == PermissionUiStatus.DENIED_PERMANENT
}

sealed interface GalleryGridRow {
    val key: String

    data class Header(
        override val key: String,
        val label: String,
        val isUnknownDate: Boolean,
        val count: Int,
    ) : GalleryGridRow

    data class Media(
        override val key: String,
        val entry: LocalMediaEntryUi,
    ) : GalleryGridRow
}

object GalleryDateGrouping {
    fun effectiveDate(item: LocalMediaItem): Long? = item.captureDateMillis ?: item.dateModifiedMillis

    fun localDate(millis: Long, zoneId: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(millis).atZone(zoneId).toLocalDate()

    fun dateLabel(
        date: LocalDate?,
        today: LocalDate,
        locale: Locale = Locale.getDefault(),
    ): String {
        if (date == null) return "Date unknown"
        if (date == today) return "Today"
        if (date == today.minusDays(1)) return "Yesterday"
        return DateTimeFormatter.ofPattern("MMM d, yyyy", locale).format(date)
    }

    /**
     * Builds grid rows. Date sorts are grouped by effective date (capture metadata when present,
     * otherwise modified date) with an explicit unknown-date section; name sorts render flat so the
     * alphabetical order is not interrupted by date headers.
     */
    fun rows(
        entries: List<LocalMediaEntryUi>,
        sort: LocalMediaSort,
        zoneId: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zoneId),
        locale: Locale = Locale.US,
    ): List<GalleryGridRow> {
        if (entries.isEmpty()) return emptyList()
        if (sort == LocalMediaSort.NAME_ASC || sort == LocalMediaSort.NAME_DESC) {
            return entries.map { entry ->
                GalleryGridRow.Media(key = "media:${entry.item.id.value}", entry = entry)
            }
        }
        val grouped = LinkedHashMap<String, MutableList<LocalMediaEntryUi>>()
        val dates = HashMap<String, LocalDate?>()
        for (entry in entries) {
            val date = effectiveDate(entry.item)?.let { localDate(it, zoneId) }
            val key = date?.let { "date:$it" } ?: "unknown"
            grouped.getOrPut(key) { ArrayList() }.add(entry)
            dates[key] = date
        }
        val rows = ArrayList<GalleryGridRow>()
        for ((key, sectionEntries) in grouped) {
            val date = dates[key]
            rows += GalleryGridRow.Header(
                key = "header:$key",
                label = dateLabel(date, today, locale),
                isUnknownDate = date == null,
                count = sectionEntries.size,
            )
            for (entry in sectionEntries) {
                rows += GalleryGridRow.Media(key = "media:${entry.item.id.value}", entry = entry)
            }
        }
        return rows
    }
}

object RelationCopy {
    fun label(relation: LocalBackupRelation): String = when (relation) {
        LocalBackupRelation.NOT_BACKED_UP -> "Not backed up"
        LocalBackupRelation.BACKED_UP -> "Backed up"
        LocalBackupRelation.LOCAL_CHANGED -> "Local file changed"
        LocalBackupRelation.REMOTE_UNAVAILABLE -> "Backup unavailable"
    }

    /** Compact tile text; the full label and explanation stay available in details and semantics. */
    fun shortLabel(relation: LocalBackupRelation): String = when (relation) {
        LocalBackupRelation.NOT_BACKED_UP -> "Local only"
        LocalBackupRelation.BACKED_UP -> "Backed up"
        LocalBackupRelation.LOCAL_CHANGED -> "Changed"
        LocalBackupRelation.REMOTE_UNAVAILABLE -> "Unavailable"
    }

    fun description(relation: LocalBackupRelation): String = when (relation) {
        LocalBackupRelation.NOT_BACKED_UP -> "No confirmed Telegram backup is associated with this local item."
        LocalBackupRelation.BACKED_UP -> "A confirmed Telegram backup matches this local file."
        LocalBackupRelation.LOCAL_CHANGED -> "The local file changed after it was backed up; the Telegram backup was not updated."
        LocalBackupRelation.REMOTE_UNAVAILABLE -> "The associated Telegram backup is reported unavailable or deleted."
    }
}

object GalleryFormatting {
    fun fileSize(bytes: Long?): String {
        if (bytes == null || bytes < 0) return "Size unknown"
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    fun duration(millis: Long?): String {
        if (millis == null || millis < 0) return "--:--"
        val totalSeconds = millis / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun dimensions(width: Int?, height: Int?): String? =
        if (width != null && height != null && width > 0 && height > 0) "$width × $height" else null

    fun dateTime(millis: Long?, zoneId: ZoneId = ZoneId.systemDefault()): String? {
        if (millis == null) return null
        return DateTimeFormatter.ofPattern("MMM d, yyyy HH:mm", Locale.getDefault())
            .format(Instant.ofEpochMilli(millis).atZone(zoneId))
    }

    fun dateBasisLabel(item: LocalMediaItem): String = when {
        item.captureDateMillis != null -> "Taken"
        item.dateModifiedMillis != null -> "Modified (capture date unknown)"
        else -> "Unknown date"
    }

    fun accessLabel(state: LocalAccessState): String = when (state) {
        LocalAccessState.ACCESSIBLE -> "Available"
        LocalAccessState.STALE -> "May be out of date"
        LocalAccessState.INACCESSIBLE -> "Not accessible"
        LocalAccessState.MISSING -> "File is no longer accessible"
    }

    fun categoryLabel(category: MediaCategory): String = when (category) {
        MediaCategory.PHOTO -> "Photo"
        MediaCategory.VIDEO -> "Video"
        MediaCategory.FILE -> "File"
    }

    fun deleteResultMessage(
        deleted: Int,
        cancelled: Int,
        failed: Int,
    ): String = when {
        deleted == 0 && cancelled > 0 && failed == 0 -> "Deletion cancelled. Nothing was removed."
        deleted == 0 && failed > 0 -> "$failed local item(s) could not be deleted. Nothing was removed."
        cancelled > 0 || failed > 0 -> buildString {
            append("Deleted $deleted local item(s).")
            if (cancelled > 0) append(" $cancelled cancelled.")
            if (failed > 0) append(" $failed failed.")
            append(" Any Telegram backup is unchanged.")
        }
        else -> "Deleted $deleted local item(s). Any Telegram backup is unchanged."
    }

    fun entryFrom(entry: LocalMediaEntry): LocalMediaEntryUi =
        LocalMediaEntryUi(item = entry.item, relation = entry.relation)
}
