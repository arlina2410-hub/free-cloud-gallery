package com.fcg.core.database

/** Projection returned by the additive read-only folder aggregate query (P2.1 A2). */
data class LocalFolderAggregate(
    val folderId: String?,
    val folderName: String?,
    val totalCount: Long,
    val photoCount: Long,
    val videoCount: Long,
    val fileCount: Long,
    val latestDateMillis: Long?,
)
