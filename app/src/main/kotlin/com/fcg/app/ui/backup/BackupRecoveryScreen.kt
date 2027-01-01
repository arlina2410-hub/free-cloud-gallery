package com.fcg.app.ui.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.database.ArchiveScanRecord
import com.fcg.core.database.ArchiveScanState
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord

@Composable
fun BackupRecoveryScreen(
    state: BackupUiState,
    callbacks: BackupCallbacks,
    modifier: Modifier = Modifier,
) {
    if (!state.gate.isUnlocked) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = FcgDimens.sm),
        ) {
            LockedBackupGatePanel(
                gate = state.gate,
                onUnlock = callbacks.onUnlockGallery,
                title = "Backup recovery is locked",
                scopeNote = "Archive scans, unavailable remote records and deletion controls are protected by device authentication. Local Gallery stays independent and available offline.",
            )
        }
        return
    }
    RecoveryContent(state = state, callbacks = callbacks, modifier = modifier)
}

@Composable
private fun RecoveryContent(
    state: BackupUiState,
    callbacks: BackupCallbacks,
    modifier: Modifier,
) {
    val colors = FcgTheme.colors
    val recovery = state.recovery
    var pendingDelete by remember { mutableStateOf<RemoteBackupRecord?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = FcgDimens.screenPaddingCompact, vertical = FcgDimens.sm),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
    ) {
        BackupBanner(
            text = "Archive rebuild scans a destination's Telegram history to reconstruct remote references after a fresh install or lost local database. It never deletes local files or changes originals.",
            icon = FcgIcons.Refresh,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = callbacks.onStartArchiveScan,
                enabled = !recovery.busy && !recovery.loading,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) {
                Icon(FcgIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Scan destination", modifier = Modifier.padding(start = FcgDimens.xs))
            }
            OutlinedButton(
                onClick = callbacks.onReconcileAvailability,
                enabled = !recovery.busy && !recovery.loading,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text("Check availability") }
        }
        if (recovery.loading || recovery.busy) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(
                    text = if (recovery.loading) "Loading recovery state…" else "Archive operation in progress…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceMuted,
                )
            }
        }
        recovery.error?.let { BackupErrorBanner(it) }

        Text(
            text = "Archive scans",
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        if (recovery.scanRecords.isEmpty()) {
            BackupMetaLine("No archive scan has been recorded yet.")
        } else {
            for (scan in recovery.scanRecords) {
                ScanCard(
                    scan = scan,
                    destinations = state.destinations.map { it.id.value to it.displayName }.toMap(),
                    busy = recovery.busy,
                    onResume = { callbacks.onResumeArchiveScan(scan.id) },
                )
            }
        }
        Text(
            text = "Scan progress is reconstructed from persisted scan pages. FCG shows real counts only and never fabricates a percentage. Interrupted scans can be resumed from their saved page token.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )

        Text(
            text = "Unavailable remote backups",
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        if (recovery.unavailable.isEmpty()) {
            BackupMetaLine("No remote backups are currently marked unavailable.")
        } else {
            for (record in recovery.unavailable) {
                RemoteRecoveryCard(
                    record = record,
                    busy = recovery.busy,
                    onVerify = { callbacks.onVerifyRemote(record.id) },
                    onDelete = { pendingDelete = record },
                )
            }
        }

        Text(
            text = "Deleted remote copies",
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        if (recovery.deletedRemote.isEmpty()) {
            BackupMetaLine("No remote copy has been confirmed deleted.")
        } else {
            for (record in recovery.deletedRemote) {
                BackupCard(containerColor = colors.surfaceContainer) {
                    Text(
                        text = record.originalDisplayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    BackupMetaLine(
                        "DELETED_REMOTE is terminal · ${BackupFormatting.formatBytes(record.originalSizeBytes)} · last verified ${
                            BackupFormatting.formatDateTime(record.lastVerifiedAtMillis)
                        }",
                    )
                    BackupMetaLine("Local files and unrestored backups are unaffected. A deleted remote copy is never shown as backed up.")
                }
            }
        }

        Text(
            text = "Verification and availability checks run through the queue over Wi-Fi/ethernet only. Existing confirmed backup timestamps may not be refreshed by a scan; remote deletion requires an explicit capability check and confirmation.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )
    }

    pendingDelete?.let { record ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete Telegram remote copy?") },
            text = {
                Text(
                    "This queues deletion of only the Telegram remote copy of “${record.originalDisplayName}”. Your local files, restored copies, hidden state and app cache are not deleted. This action cannot be undone for the remote copy.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        callbacks.onDeleteRemoteCopy(record.id)
                    },
                ) { Text("Delete remote copy") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ScanCard(
    scan: ArchiveScanRecord,
    destinations: Map<String, String>,
    busy: Boolean,
    onResume: () -> Unit,
) {
    val colors = FcgTheme.colors
    val destinationName = destinations[scan.destinationId.value] ?: scan.destinationId.value
    val stateLabel = when (scan.state) {
        ArchiveScanState.IN_PROGRESS -> "In progress"
        ArchiveScanState.COMPLETED -> "Completed"
        ArchiveScanState.FAILED -> "Failed"
        ArchiveScanState.CANCELLED -> "Cancelled"
    }
    BackupCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        ) {
            Icon(
                imageVector = when (scan.state) {
                    ArchiveScanState.COMPLETED -> FcgIcons.Check
                    ArchiveScanState.FAILED -> FcgIcons.Error
                    ArchiveScanState.CANCELLED -> FcgIcons.Close
                    ArchiveScanState.IN_PROGRESS -> FcgIcons.Refresh
                },
                contentDescription = null,
                tint = when (scan.state) {
                    ArchiveScanState.COMPLETED -> colors.success
                    ArchiveScanState.FAILED -> colors.error
                    else -> colors.primary
                },
                modifier = Modifier.size(FcgDimens.iconSize),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Destination: $destinationName",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                )
                Text(
                    text = stateLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary,
                )
            }
        }
        BackupMetaLine("Started: ${BackupFormatting.formatDateTime(scan.startedAtMillis)}")
        BackupMetaLine("Completed: ${BackupFormatting.formatDateTime(scan.completedAtMillis)}")
        BackupMetaLine(
            "Pages scanned: ${scan.pagesScanned} · Items seen: ${scan.itemsSeen} · Reconstructed: ${scan.itemsReconstructed}",
        )
        scan.lastErrorCategory?.let { category ->
            Text(
                text = category.userMessage,
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
            )
        }
        scan.redactedDetail?.takeIf { it.isNotBlank() }?.let { BackupMetaLine(it) }
        if (scan.state != ArchiveScanState.COMPLETED) {
            OutlinedButton(
                onClick = onResume,
                enabled = !busy,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text(if (scan.state == ArchiveScanState.IN_PROGRESS) "Resume interrupted scan" else "Retry / resume scan") }
        }
    }
}

@Composable
private fun RemoteRecoveryCard(
    record: RemoteBackupRecord,
    busy: Boolean,
    onVerify: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = FcgTheme.colors
    BackupCard {
        Text(
            text = record.originalDisplayName,
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurface,
        )
        BackupMetaLine(
            "${BackupFormatting.formatBytes(record.originalSizeBytes)} · Status: ${record.status.name} · Last verified ${
                BackupFormatting.formatDateTime(record.lastVerifiedAtMillis)
            }",
        )
        BackupMetaLine("Integrity: ${BackupFormatting.integrityLabel(record.integrity.level)}")
        BackupMetaLine("The local copy (if present) is separate and remains unchanged by remote verification or deletion.")
        Row(horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
            OutlinedButton(
                onClick = onVerify,
                enabled = !busy,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text("Verify remote") }
            OutlinedButton(
                onClick = onDelete,
                enabled = !busy,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text("Delete remote…") }
        }
    }
}
