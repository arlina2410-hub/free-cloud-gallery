package com.fcg.app.ui.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.model.PreflightOutcome

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupRestoreSheet(
    plan: RestorePlanUi,
    outcomes: Map<com.fcg.core.model.RemoteBackupId, String>,
    callbacks: BackupCallbacks,
) {
    val colors = FcgTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val hasDuplicates = plan.duplicateRiskIds.isNotEmpty()
    val unresolvedDuplicate = hasDuplicates && !plan.explicitDuplicateRequested
    val readyCount = plan.records.count { record ->
        outcomes[record.id]?.startsWith("Queued") == true ||
            (plan.preflightByBackup[record.id] is PreflightOutcome.Ready)
    }
    val canConfirm = !plan.enqueuing &&
        readyCount > 0 &&
        !unresolvedDuplicate &&
        outcomes.values.none { it.startsWith("Queued") }
    val galleryTargetAllowed = canUseTargetOption(plan.records, RestoreTargetOption.GALLERY_LOCATION)

    ModalBottomSheet(
        onDismissRequest = callbacks.onDismissRestore,
        sheetState = sheetState,
        containerColor = colors.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FcgDimens.md)
                .navigationBarsPadding()
                .padding(bottom = FcgDimens.lg),
            verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            ) {
                Icon(
                    imageVector = FcgIcons.Refresh,
                    contentDescription = null,
                    tint = colors.backup,
                    modifier = Modifier.size(FcgDimens.iconSize),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Restore confirmed backups",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = "${plan.records.size} confirmed item(s) selected",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted,
                    )
                }
                if (!plan.enqueuing) {
                    IconButton(onClick = callbacks.onDismissRestore) {
                        Icon(FcgIcons.Close, contentDescription = "Close restore plan")
                    }
                }
            }

            BackupBanner(
                text = "Restore downloads the original bytes into a new local copy. Restoring never deletes the remote backup or replaces an existing local file without conflict handling.",
                icon = FcgIcons.Info,
            )

            Text(
                text = "Restore target",
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            for (option in RestoreTargetOption.entries) {
                val enabled = !plan.enqueuing && (option != RestoreTargetOption.GALLERY_LOCATION || galleryTargetAllowed)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(
                            selected = plan.targetOption == option,
                            enabled = enabled,
                            role = Role.RadioButton,
                            onClick = { callbacks.onUpdateRestoreTarget(option) },
                        )
                        .padding(horizontal = FcgDimens.xxs, vertical = FcgDimens.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                ) {
                    RadioButton(
                        selected = plan.targetOption == option,
                        onClick = null,
                        enabled = enabled,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface,
                        )
                        Text(
                            text = when (option) {
                                RestoreTargetOption.GALLERY_LOCATION ->
                                    if (galleryTargetAllowed) {
                                        "Photos restore to Pictures/FCG; videos restore to Movies/FCG."
                                    } else {
                                        "Not available for this batch: non-photo/video files restore only to Downloads."
                                    }
                                RestoreTargetOption.DOWNLOADS ->
                                    "All files restore to Download/FCG through Android MediaStore."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceMuted,
                        )
                    }
                }
            }

            BackupBanner(
                text = "Restored files are written through Android MediaStore to the selected FCG folder with conflict-safe names. They are separate from the app cache and from the remote copy.",
                icon = FcgIcons.Folder,
            )

            NetworkPolicyChooser(
                policy = plan.networkPolicy,
                chargingOnly = plan.chargingOnly,
                onPolicyChange = { callbacks.onUpdateRestoreNetwork(it, plan.chargingOnly) },
                onChargingChange = { callbacks.onUpdateRestoreNetwork(plan.networkPolicy, it) },
                enabled = !plan.enqueuing,
            )

            if (hasDuplicates) {
                BackupBanner(
                    text = "One or more items were already restored to this target location. By default they are blocked to avoid duplicates.",
                    icon = FcgIcons.Warning,
                    containerColor = colors.warningContainer,
                    contentColor = colors.onSemanticContainer,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(
                            selected = plan.explicitDuplicateRequested,
                            enabled = !plan.enqueuing,
                            role = Role.Checkbox,
                            onClick = {
                                callbacks.onSetRestoreExplicitDuplicate(!plan.explicitDuplicateRequested)
                            },
                        )
                        .padding(horizontal = FcgDimens.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                ) {
                    androidx.compose.material3.Checkbox(
                        checked = plan.explicitDuplicateRequested,
                        onCheckedChange = null,
                        enabled = !plan.enqueuing,
                    )
                    Text(
                        text = "I understand and want to restore duplicate copies anyway",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                    )
                }
            }

            Text(
                text = "Per-item preflight",
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            for (record in plan.records) {
                val outcome = plan.preflightByBackup[record.id]
                val result = outcomes[record.id]
                val target = plan.targetLocationRef(record)
                BackupCard {
                    Text(
                        text = record.originalDisplayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                        maxLines = 2,
                    )
                    BackupMetaLine(
                        "${BackupFormatting.formatBytes(record.originalSizeBytes)} · Target: $target",
                    )
                    val outcomeText = result ?: when (outcome) {
                        PreflightOutcome.Ready -> "Ready — ${BackupFormatting.formatBytes(record.originalSizeBytes)} will be restored"
                        is PreflightOutcome.Blocked -> "Blocked: ${outcome.category.userMessage}"
                        is PreflightOutcome.Wait -> "Waiting: ${outcome.category.userMessage}"
                        null -> "Preflight pending"
                    }
                    Text(
                        text = outcomeText,
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            result?.startsWith("Queued") == true -> colors.success
                            result?.startsWith("Not queued") == true -> colors.error
                            outcome is PreflightOutcome.Ready -> colors.success
                            outcome is PreflightOutcome.Blocked -> colors.error
                            outcome is PreflightOutcome.Wait -> colors.warning
                            else -> colors.onSurfaceMuted
                        },
                    )
                    val detail = when (outcome) {
                        is PreflightOutcome.Blocked -> outcome.detail
                        is PreflightOutcome.Wait -> outcome.detail
                        else -> null
                    }
                    if (detail != null && result == null) {
                        BackupMetaLine(detail)
                    }
                    if (outcome is PreflightOutcome.Ready && result == null && plan.explicitDuplicateRequested &&
                        record.id in plan.duplicateRiskIds
                    ) {
                        BackupMetaLine("An explicit duplicate request will use a fresh confirmation nonce.")
                    }
                }
            }

            if (plan.enqueuing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = "Queueing restores…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs, Alignment.End),
            ) {
                if (outcomes.isNotEmpty() && !plan.enqueuing) {
                    Button(
                        onClick = callbacks.onDismissRestore,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) { Text("Done") }
                } else {
                    TextButton(
                        onClick = callbacks.onDismissRestore,
                        enabled = !plan.enqueuing,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) { Text("Cancel") }
                    Button(
                        onClick = callbacks.onConfirmRestore,
                        enabled = canConfirm,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) {
                        Text(if (plan.enqueuing) "Queueing…" else "Queue ${readyCount.coerceAtLeast(0)} restore(s)")
                    }
                }
            }
        }
    }
}
