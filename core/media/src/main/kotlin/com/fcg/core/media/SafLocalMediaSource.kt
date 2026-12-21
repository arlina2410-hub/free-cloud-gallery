package com.fcg.core.media

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.fcg.core.model.HashState
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalMediaSource
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaDiscoveryFailure
import com.fcg.core.model.MediaDiscoveryResult
import com.fcg.core.model.MediaPermissionSnapshot
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.StableIds
import com.fcg.core.model.TimeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Read-only discovery over a user-granted Storage Access Framework document tree. Recursion is
 * bounded and cycle-protected; any per-directory failure is reported without exposing paths.
 */
class SafLocalMediaSource(
    private val context: Context,
    private val treeUri: Uri,
    private val timeProvider: TimeProvider,
    maxDepth: Int = 32,
    maxEntries: Int = 100_000,
    private val grantValidator: (Uri) -> Boolean = { uri ->
        context.contentResolver.persistedUriPermissions.any { permission ->
            permission.isReadPermission && permission.uri == uri
        }
    },
) : LocalMediaSource {
    override val sourceKind: LocalSourceKind = LocalSourceKind.SAF

    private val depthLimit = maxDepth
    private val entryLimit = maxEntries

    override suspend fun discover(nowMillis: Long): MediaDiscoveryResult = withContext(Dispatchers.IO) {
        if (!grantValidator(treeUri)) {
            return@withContext MediaDiscoveryResult(
                permission = MediaPermissionSnapshot(
                    state = MediaPermissionState.DENIED,
                    availableCategories = emptySet(),
                    observedAtMillis = nowMillis,
                ),
                items = emptyList(),
                failures = listOf(MediaDiscoveryFailure("The selected folder grant is no longer available")),
            )
        }
        if (depthLimit < 0 || entryLimit < 0) {
            return@withContext MediaDiscoveryResult(
                permission = MediaPermissionSnapshot(
                    state = MediaPermissionState.UNKNOWN,
                    availableCategories = emptySet(),
                    observedAtMillis = nowMillis,
                ),
                items = emptyList(),
                failures = listOf(MediaDiscoveryFailure("Invalid scan bounds")),
            )
        }
        val rootId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Exception) {
            return@withContext MediaDiscoveryResult(
                permission = MediaPermissionSnapshot(
                    state = MediaPermissionState.DENIED,
                    availableCategories = emptySet(),
                    observedAtMillis = nowMillis,
                ),
                items = emptyList(),
                failures = listOf(MediaDiscoveryFailure("The folder URI is not a valid document tree")),
            )
        }
        val items = ArrayList<LocalMediaItem>()
        val failures = ArrayList<MediaDiscoveryFailure>()
        val visited = HashSet<String>()
        data class Directory(val documentId: String, val folderId: String?, val folderName: String?, val depth: Int)
        val stack = ArrayDeque<Directory>()
        stack.addLast(Directory(rootId, null, null, 0))
        var truncated = false
        while (stack.isNotEmpty() && !truncated) {
            val directory = stack.removeLast()
            if (!visited.add(directory.documentId)) continue
            if (directory.depth > depthLimit) {
                failures += MediaDiscoveryFailure("Folder nesting exceeded the safe scan depth")
                continue
            }
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, directory.documentId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
            val cursor = try {
                context.contentResolver.query(childrenUri, projection, null, null, null)
            } catch (_: SecurityException) {
                failures += MediaDiscoveryFailure("Folder access was denied")
                continue
            } catch (_: Exception) {
                failures += MediaDiscoveryFailure("Folder could not be queried")
                continue
            }
            if (cursor == null) {
                failures += MediaDiscoveryFailure("Folder returned no result")
                continue
            }
            cursor.use { c ->
                val idIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modifiedIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                if (idIndex < 0 || nameIndex < 0 || mimeIndex < 0) {
                    failures += MediaDiscoveryFailure("Folder result had an unexpected schema")
                    return@use
                }
                while (c.moveToNext()) {
                    if (items.size >= entryLimit) {
                        truncated = true
                        failures += MediaDiscoveryFailure("Folder contains more entries than the safe scan limit")
                        break
                    }
                    try {
                        val documentId = c.getString(idIndex)
                        val displayName = c.getString(nameIndex)
                        val mime = c.getString(mimeIndex)
                        if (documentId.isNullOrBlank()) {
                            failures += MediaDiscoveryFailure("Folder entry had no document id")
                            continue
                        }
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (directory.depth + 1 <= depthLimit) {
                                val name = displayName?.takeIf { it.isNotBlank() } ?: "Folder"
                                stack.addLast(
                                    Directory(
                                        documentId = documentId,
                                        folderId = directory.documentId,
                                        folderName = displayName?.takeIf { it.isNotBlank() } ?: directory.folderName,
                                        depth = directory.depth + 1,
                                    ),
                                )
                            } else {
                                failures += MediaDiscoveryFailure("Folder nesting exceeded the safe scan depth")
                            }
                            continue
                        }
                        if (displayName.isNullOrBlank()) {
                            failures += MediaDiscoveryFailure("Folder entry was missing a display name")
                            continue
                        }
                        val lastModified = if (modifiedIndex >= 0 && !c.isNull(modifiedIndex)) {
                            c.getLong(modifiedIndex).takeIf { it > 0 }
                        } else {
                            null
                        }
                        val size = if (sizeIndex >= 0 && !c.isNull(sizeIndex)) {
                            c.getLong(sizeIndex).takeIf { it >= 0 }
                        } else {
                            null
                        }
                        val sourceIdentity = "saf:$documentId"
                        val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                        items += LocalMediaItem(
                            id = StableIds.localMediaId(LocalSourceKind.SAF, sourceIdentity),
                            sourceKind = LocalSourceKind.SAF,
                            sourceIdentity = sourceIdentity,
                            contentUri = documentUri.toString(),
                            accessState = LocalAccessState.ACCESSIBLE,
                            permissionState = MediaPermissionState.FULL,
                            displayName = displayName,
                            mimeType = mime,
                            sizeBytes = size,
                            captureDateMillis = null,
                            dateModifiedMillis = lastModified,
                            width = null,
                            height = null,
                            durationMs = null,
                            sha256 = null,
                            hashState = HashState.NOT_COMPUTED,
                            hidden = false,
                            folderId = directory.folderId,
                            folderName = directory.folderName,
                            lastIndexedAtMillis = nowMillis,
                        )
                    } catch (_: Exception) {
                        failures += MediaDiscoveryFailure("Folder entry could not be read")
                    }
                }
            }
        }
        MediaDiscoveryResult(
            permission = MediaPermissionSnapshot(
                state = MediaPermissionState.FULL,
                availableCategories = setOf(MediaCategory.PHOTO, MediaCategory.VIDEO, MediaCategory.FILE),
                observedAtMillis = nowMillis,
            ),
            items = items,
            failures = failures,
        )
    }
}
