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
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkState

@Composable
fun BackupQueueScreen(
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
            )
        }
        return
    }
    val colors = FcgTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = FcgDimens.screenPaddingCompact, vertical = FcgDimens.sm),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
    ) {
        BackupBanner(
            text = "Queue progress shows the real recorded work stage and reported bytes only. FCG does not invent a percentage. Pausing stops new items from starting; an item already transferring finishes its current step.",
            icon = FcgIcons.Info,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.queuePaused) {
                Button(
                    onClick = callbacks.onResumeQueue,
                    enabled = !state.queueBusy,
                    modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                ) { Text("Resume queue") }
            } else {
                OutlinedButton(
                    onClick = callbacks.onPauseQueue,
                    enabled = !state.queueBusy,
                    modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                ) { Text("Pause queue") }
            }
            OutlinedButton(
                onClick = callbacks.onRefreshQueue,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) {
                Icon(FcgIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Refresh", modifier = Modifier.padding(start = FcgDimens.xs))
            }
        }
        if (state.queuePaused) {
            BackupBanner(
                text = "Queue is paused. Paused items will not run until you resume.",
                icon = FcgIcons.PauseFill,
                containerColor = colors.warningContainer,
                contentColor = colors.onSemanticContainer,
            )
        }
        if (state.workItems.isEmpty()) {
            BackupEmptyState(
                icon = FcgIcons.Checklist,
                title = "No backup work items",
                body = "Manual backups, automatic rule matches, restores, verification and remote deletion appear here with their real state.",
            )
        } else {
            Text(
                text = "${state.workItems.size} work item(s)",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            for (ui in state.workItems) {
                WorkItemCard(ui = ui, state = state, callbacks = callbacks)
            }
        }
    }
}

@Composable
private fun WorkItemCard(
    ui: WorkItemUi,
    state: BackupUiState,
    callbacks: BackupCallbacks,
) {
    val colors = FcgTheme.colors
    val item = ui.item
    val destinationName = item.destinationId?.let { id ->
        state.destinations.firstOrNull { it.id == id }?.displayName ?: id.value
    }
    BackupCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        ) {
            Icon(
                imageVector = when (item.operation) {
                    WorkOperation.UPLOAD -> FcgIcons.CloudUpload
                    WorkOperation.RESTORE -> FcgIcons.Refresh
                    WorkOperation.VERIFY_REMOTE -> FcgIcons.Check
                    WorkOperation.DELETE_REMOTE -> FcgIcons.Delete
                    WorkOperation.RECONCILE -> FcgIcons.Schedule
                },
                contentDescription = null,
                tint = when (item.state) {
                    WorkState.FAILED, WorkState.LOCAL_MISSING, WorkState.AUTH_REQUIRED -> colors.error
                    WorkState.CONFIRMED, WorkState.COMPLETED -> colors.success
                    else -> colors.primary
                },
                modifier = Modifier.size(FcgDimens.iconSize),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = ui.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 2,
                )
                Text(
                    text = "${ui.operationLabel} · ${ui.stateLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary,
                )
            }
        }
        Text(
            text = ui.stateHelp,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )
        if (item.attemptCount > 0) {
            BackupMetaLine("Attempts: ${item.attemptCount}")
        }
        if (item.operation == WorkOperation.RESTORE && !item.restoreTargetLocationRef.isNullOrBlank()) {
            BackupMetaLine("Restore target: ${item.restoreTargetLocationRef}")
        }
        if (!destinationName.isNullOrBlank()) {
            BackupMetaLine("Destination: $destinationName")
        }
        BackupMetaLine(
            "Network: ${BackupFormatting.networkPolicyLabel(item.networkPolicy)}${if (item.chargingOnly) " · charging only" else ""}",
        )
        if (item.nextAttemptAtMillis != null &&
            (item.state == WorkState.RETRY_WAIT || item.state == WorkState.WAITING_CONSTRAINTS)
        ) {
            BackupMetaLine("Next attempt after: ${BackupFormatting.formatDateTime(item.nextAttemptAtMillis)}")
        }
        if (item.operation == WorkOperation.UPLOAD || item.operation == WorkOperation.RESTORE) {
            val total = item.totalBytes
            if (total != null && total > 0L && item.progressBytes > 0L) {
                BackupMetaLine(
                    "Reported bytes: ${BackupFormatting.formatBytes(item.progressBytes)} of ${BackupFormatting.formatBytes(total)} (stage evidence only)",
                )
            }
        }
        ui.errorMessage?.takeIf { it.isNotBlank() }?.let { message ->
            BackupBanner(
                text = message,
                icon = FcgIcons.Warning,
                containerColor = colors.errorContainer,
                contentColor = colors.onErrorContainer,
            )
        }
        if (ui.canRetry || ui.canCancel) {
            Row(horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
                if (ui.canRetry) {
                    OutlinedButton(
                        onClick = { callbacks.onRetryWork(item.id) },
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) { Text("Retry") }
                }
                if (ui.canCancel) {
                    OutlinedButton(
                        onClick = { callbacks.onCancelWork(item.id) },
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) { Text("Cancel item") }
                }
            }
        }
    }
}
