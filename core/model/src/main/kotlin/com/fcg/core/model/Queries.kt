package com.fcg.core.model

/**
 * Additive read-only query contracts for the local gallery (P2.1 A2). These types describe catalog
 * views only; they add no persisted state and never change existing Phase 1 semantics.
 */
enum class LocalMediaVisibility {
    VISIBLE,
    HIDDEN,
    ALL,
}

enum class LocalMediaSort {
    NEWEST_FIRST,
    OLDEST_FIRST,
    NAME_ASC,
    NAME_DESC,
}

/** How an item's effective gallery date was chosen: capture metadata first, then date modified. */
enum class LocalDateBasis {
    CAPTURE,
    MODIFIED,
    UNKNOWN,
}

data class LocalMediaQuery(
    val visibility: LocalMediaVisibility = LocalMediaVisibility.VISIBLE,
    val category: MediaCategory? = null,
    val folderId: String? = null,
    val unknownFolderOnly: Boolean = false,
    val search: String? = null,
    val dateFromMillis: Long? = null,
    val dateToMillis: Long? = null,
    val unknownDateOnly: Boolean = false,
    val sort: LocalMediaSort = LocalMediaSort.NEWEST_FIRST,
    val limit: Int = DEFAULT_PAGE_SIZE,
    val offset: Int = 0,
) {
    init {
        require(limit > 0) { "limit must be positive" }
        require(offset >= 0) { "offset must not be negative" }
        require(folderId == null || !unknownFolderOnly) {
            "folderId and unknownFolderOnly are mutually exclusive"
        }
        require(dateFromMillis == null || dateToMillis == null || dateFromMillis <= dateToMillis) {
            "dateFromMillis must not be after dateToMillis"
        }
    }

    /** Returns the same query positioned at another page; total ordering stays deterministic. */
    fun page(offset: Int, limit: Int = this.limit): LocalMediaQuery = copy(offset = offset, limit = limit)

    fun withLimit(newLimit: Int): LocalMediaQuery = copy(limit = newLimit)

    companion object {
        const val DEFAULT_PAGE_SIZE = 60
    }
}

data class LocalMediaPage(
    val items: List<LocalMediaItem>,
    val totalCount: Int,
    val offset: Int,
    val limit: Int,
) {
    val hasMore: Boolean get() = offset + items.size < totalCount
    val nextOffset: Int get() = offset + items.size
    val isFirstPage: Boolean get() = offset == 0
}

/** Per-folder aggregate over the non-hidden local catalogue; folderId/folderName may be null. */
data class LocalFolderSummary(
    val folderId: String?,
    val folderName: String?,
    val totalCount: Int,
    val photoCount: Int,
    val videoCount: Int,
    val fileCount: Int,
    val latestDateMillis: Long?,
)

/** A local item paired with its current copy relationship to confirmed/unavailable backups. */
data class LocalMediaEntry(
    val item: LocalMediaItem,
    val relation: LocalBackupRelation,
)

data class LocalMediaPageWithRelations(
    val entries: List<LocalMediaEntry>,
    val totalCount: Int,
    val offset: Int,
    val limit: Int,
) {
    val hasMore: Boolean get() = offset + entries.size < totalCount
    val nextOffset: Int get() = offset + entries.size
    val isFirstPage: Boolean get() = offset == 0
}

/** Gallery effective date: capture metadata when present, otherwise the source modified date. */
fun LocalMediaItem.effectiveDateMillis(): Long? = captureDateMillis ?: dateModifiedMillis

fun LocalMediaItem.dateBasis(): LocalDateBasis = when {
    captureDateMillis != null -> LocalDateBasis.CAPTURE
    dateModifiedMillis != null -> LocalDateBasis.MODIFIED
    else -> LocalDateBasis.UNKNOWN
}
