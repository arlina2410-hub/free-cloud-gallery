package com.fcg.core.media

import android.annotation.SuppressLint
import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalSourceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Result of one platform deletion step (owner-approved P2.1 addendum A1). A step either completes
 * with per-item truth or asks the UI to launch the OS deletion confirmation and report back.
 */
sealed interface LocalDeleteStep {
    data class Done(
        val deleted: Set<LocalMediaId> = emptySet(),
        val cancelled: Set<LocalMediaId> = emptySet(),
        val failed: Map<LocalMediaId, ErrorCategory> = emptyMap(),
    ) : LocalDeleteStep

    data class NeedsConfirmation(
        val intentSender: IntentSender,
        val pending: List<LocalMediaItem>,
        val deletedSoFar: Set<LocalMediaId> = emptySet(),
        val failedSoFar: Map<LocalMediaId, ErrorCategory> = emptyMap(),
    ) : LocalDeleteStep
}

/**
 * Platform local media deletion boundary. Implementations never touch remote backups, FCG
 * catalogue rows or Telegram; callers may remove catalogue entries only for IDs reported deleted.
 */
interface LocalDeleteService {
    suspend fun requestDelete(items: List<LocalMediaItem>): LocalDeleteStep

    suspend fun completeAfterConfirmation(
        pending: List<LocalMediaItem>,
        confirmed: Boolean,
        deletedSoFar: Set<LocalMediaId> = emptySet(),
        failedSoFar: Map<LocalMediaId, ErrorCategory> = emptyMap(),
    ): LocalDeleteStep
}

/**
 * MediaStore-backed local deletion using the OS consent model:
 * - API 30+: direct delete where allowed; otherwise MediaStore.createDeleteRequest batch consent.
 * - API 29: direct delete; RecoverableSecurityException launches the per-item OS consent dialog and
 *   deletion is retried only after the user approves.
 * SAF sources are not wired in P2.1 (D-P2-08); those items fail as unsupported rather than being
 * removed from the catalogue without a platform delete.
 */
class AndroidLocalDeleteService(
    context: Context,
    private val sdkProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val deleteRequestFactory: (ContentResolver, List<Uri>) -> IntentSender = { resolver, uris ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaStore.createDeleteRequest(resolver, uris).intentSender
        } else {
            throw IllegalStateException("Delete requests require Android 11+")
        }
    },
    private val recoverableIntentSender: (SecurityException) -> IntentSender? = { error ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && error is RecoverableSecurityException) {
            error.userAction.actionIntent.intentSender
        } else {
            null
        }
    },
) : LocalDeleteService {
    private val resolver: ContentResolver = context.applicationContext.contentResolver

    override suspend fun requestDelete(items: List<LocalMediaItem>): LocalDeleteStep =
        withContext(Dispatchers.IO) {
            val distinct = items.distinctBy { it.id }
            if (distinct.isEmpty()) return@withContext LocalDeleteStep.Done()
            val valid = ArrayList<Pair<LocalMediaItem, Uri>>()
            val failed = LinkedHashMap<LocalMediaId, ErrorCategory>()
            for (item in distinct) {
                val uri = validatedUri(item)
                if (uri == null) {
                    failed[item.id] = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE
                } else {
                    valid += item to uri
                }
            }
            if (valid.isEmpty()) {
                return@withContext LocalDeleteStep.Done(failed = failed)
            }

            val deleted = LinkedHashSet<LocalMediaId>()
            val needsConsent = ArrayList<Pair<LocalMediaItem, Uri>>()
            val recoverable = ArrayList<Pair<LocalMediaItem, IntentSender>>()
            for ((item, uri) in valid) {
                when (val direct = deleteDirect(uri)) {
                    is DirectOutcome.Deleted -> deleted += item.id
                    is DirectOutcome.Failed -> failed[item.id] = direct.category
                    is DirectOutcome.SecurityBlocked -> {
                        if (sdkProvider() >= Build.VERSION_CODES.R) {
                            needsConsent += item to uri
                        } else {
                            val sender = recoverableIntentSender(direct.error)
                            if (sender != null) {
                                recoverable += item to sender
                            } else {
                                failed[item.id] = ErrorCategory.PERMISSION_REVOKED
                            }
                        }
                    }
                }
            }

            if (needsConsent.isNotEmpty()) {
                val sender = try {
                    deleteRequestFactory(resolver, needsConsent.map { it.second })
                } catch (_: SecurityException) {
                    for ((item, _) in needsConsent) failed[item.id] = ErrorCategory.PERMISSION_REVOKED
                    return@withContext LocalDeleteStep.Done(deleted = deleted, failed = failed)
                } catch (_: Exception) {
                    for ((item, _) in needsConsent) failed[item.id] = ErrorCategory.UNKNOWN_REDACTED
                    return@withContext LocalDeleteStep.Done(deleted = deleted, failed = failed)
                }
                return@withContext LocalDeleteStep.NeedsConfirmation(
                    intentSender = sender,
                    pending = needsConsent.map { it.first },
                    deletedSoFar = deleted,
                    failedSoFar = failed,
                )
            }

            if (recoverable.isNotEmpty()) {
                val first = recoverable.first()
                val remaining = ArrayList<LocalMediaItem>()
                // Already-confirmed items are retried after this consent; only the first blocked
                // item's own security exception supplies the OS intent sender on Android 10.
                remaining += first.first
                for (index in 1 until recoverable.size) remaining += recoverable[index].first
                return@withContext LocalDeleteStep.NeedsConfirmation(
                    intentSender = first.second,
                    pending = remaining,
                    deletedSoFar = deleted,
                    failedSoFar = failed,
                )
            }

            LocalDeleteStep.Done(deleted = deleted, failed = failed)
        }

    override suspend fun completeAfterConfirmation(
        pending: List<LocalMediaItem>,
        confirmed: Boolean,
        deletedSoFar: Set<LocalMediaId>,
        failedSoFar: Map<LocalMediaId, ErrorCategory>,
    ): LocalDeleteStep = withContext(Dispatchers.IO) {
        val failed = LinkedHashMap(failedSoFar)
        val deleted = LinkedHashSet(deletedSoFar)
        if (!confirmed) {
            return@withContext LocalDeleteStep.Done(
                deleted = deleted,
                cancelled = pending.mapTo(LinkedHashSet()) { it.id },
                failed = failed,
            )
        }
        val stillNeedsConsent = ArrayList<Pair<LocalMediaItem, IntentSender>>()
        for (item in pending) {
            val uri = validatedUri(item)
            if (uri == null) {
                failed[item.id] = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE
                continue
            }
            when (val direct = deleteDirect(uri)) {
                is DirectOutcome.Deleted -> deleted += item.id
                is DirectOutcome.Failed -> failed[item.id] = direct.category
                is DirectOutcome.SecurityBlocked -> {
                    val sender = if (sdkProvider() < Build.VERSION_CODES.R) {
                        recoverableIntentSender(direct.error)
                    } else {
                        null
                    }
                    if (sender != null) {
                        stillNeedsConsent += item to sender
                    } else {
                        failed[item.id] = ErrorCategory.PERMISSION_REVOKED
                    }
                }
            }
        }
        if (stillNeedsConsent.isNotEmpty()) {
            val first = stillNeedsConsent.first()
            return@withContext LocalDeleteStep.NeedsConfirmation(
                intentSender = first.second,
                pending = stillNeedsConsent.map { it.first },
                deletedSoFar = deleted,
                failedSoFar = failed,
            )
        }
        LocalDeleteStep.Done(deleted = deleted, failed = failed)
    }

    private sealed interface DirectOutcome {
        data object Deleted : DirectOutcome
        data class SecurityBlocked(val error: SecurityException) : DirectOutcome
        data class Failed(val category: ErrorCategory) : DirectOutcome
    }

    private fun deleteDirect(uri: Uri): DirectOutcome = try {
        val rows = resolver.delete(uri, null, null)
        if (rows > 0) {
            DirectOutcome.Deleted
        } else if (!rowExists(uri)) {
            DirectOutcome.Deleted
        } else {
            DirectOutcome.Failed(ErrorCategory.UNKNOWN_REDACTED)
        }
    } catch (error: SecurityException) {
        // The row may have disappeared after consent (for example removed by the OS batch);
        // reconcile a missing row as deleted instead of reporting a permission failure.
        if (!rowExists(uri)) DirectOutcome.Deleted else DirectOutcome.SecurityBlocked(error)
    } catch (_: Exception) {
        DirectOutcome.Failed(ErrorCategory.UNKNOWN_REDACTED)
    }

    @SuppressLint("Recycle")
    private fun rowExists(uri: Uri): Boolean = try {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { cursor ->
            cursor.moveToFirst()
        } ?: false
    } catch (_: SecurityException) {
        true
    } catch (_: Exception) {
        true
    }

    private fun validatedUri(item: LocalMediaItem): Uri? {
        if (item.sourceKind != LocalSourceKind.MEDIASTORE) return null
        val raw = item.contentUri?.takeIf { it.isNotBlank() } ?: return null
        val uri = try {
            Uri.parse(raw)
        } catch (_: Exception) {
            return null
        }
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        if (uri.authority != MediaStore.AUTHORITY) return null
        return uri
    }
}
