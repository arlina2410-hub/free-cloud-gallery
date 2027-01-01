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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.PreflightOutcome

/** Pure text helpers for preflight outcomes shared by manual backup and restore. */
object PreflightPresentation {
    fun label(outcome: PreflightOutcome): String = when (outcome) {
        PreflightOutcome.Ready -> "Ready"
        is PreflightOutcome.Blocked -> "Blocked: ${outcome.category.userMessage}"
        is PreflightOutcome.Wait -> "Waiting: ${outcome.category.userMessage}"
    }

    fun detail(outcome: PreflightOutcome): String? = when (outcome) {
        PreflightOutcome.Ready -> null
        is PreflightOutcome.Blocked -> outcome.detail
        is PreflightOutcome.Wait -> outcome.detail
    }

    fun isReady(outcome: PreflightOutcome?): Boolean = outcome is PreflightOutcome.Ready
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManualBackupSheet(
    plan: ManualBackupUiState,
    callbacks: BackupCallbacks,
) {
    val colors = FcgTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val canConfirm = plan.destination?.canAcceptNewWork == true &&
        plan.hasReadyItems &&
        !plan.queueing &&
        !plan.finished

    ModalBottomSheet(
        onDismissRequest = callbacks.onDismissManualBackup,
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
                    imageVector = FcgIcons.CloudUpload,
                    contentDescription = null,
                    tint = colors.backup,
                    modifier = Modifier.size(FcgDimens.iconSize),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Back up selected items",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = "${plan.items.size} explicitly selected item(s)",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted,
                    )
                }
                if (!plan.queueing) {
                    IconButton(onClick = callbacks.onDismissManualBackup) {
                        Icon(FcgIcons.Close, contentDescription = "Close manual backup")
                    }
                }
            }

            BackupBanner(
                text = "Only the items you selected are planned. Originals upload unchanged: FCG never compresses, transcodes, splits or truncates a file to fit a limit.",
                icon = FcgIcons.Info,
            )

            plan.destinationProblem?.let { problem ->
                BackupErrorBanner(problem)
            }
            plan.destination?.let { destination ->
                BackupCard(containerColor = colors.surfaceContainer) {
                    Text(
                        text = "Destination: ${destination.displayName}",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    BackupMetaLine(
                        "${BackupFormatting.destinationKindLabel(destination.kind)} · ${
                            BackupFormatting.destinationAvailabilityLabel(destination.availability)
                        }",
                    )
                    BackupMetaLine(
                        "Maximum upload: ${
                            destination.capabilities.maxUploadBytes?.let { BackupFormatting.formatBytes(it) }
                                ?: "Unknown — not guaranteed unlimited"
                        }",
                    )
                }
            }

            Text(
                text = "Preflight results",
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            for (entry in plan.items) {
                ManualItemRow(entry)
            }

            if (!plan.finished) {
                NetworkPolicyChooser(
                    policy = plan.networkPolicy,
                    chargingOnly = plan.chargingOnly,
                    onPolicyChange = { callbacks.onUpdateManualBackupPolicy(it, plan.chargingOnly) },
                    onChargingChange = { callbacks.onUpdateManualBackupPolicy(plan.networkPolicy, it) },
                    enabled = !plan.queueing,
                )
            }

            plan.summary?.let { summary ->
                BackupSuccessBanner(summary)
            }

            if (plan.queueing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                ) {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = "Queueing selected items…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs, Alignment.End),
            ) {
                if (plan.finished) {
                    Button(
                        onClick = callbacks.onDismissManualBackup,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) { Text("Done") }
                } else {
                    TextButton(
                        onClick = callbacks.onDismissManualBackup,
                        enabled = !plan.queueing,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) { Text("Cancel") }
                    Button(
                        onClick = callbacks.onConfirmManualBackup,
                        enabled = canConfirm,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) {
                        Text(if (plan.hasReadyItems) "Queue backup" else "Nothing ready to queue")
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualItemRow(entry: ManualBackupItemUi) {
    val colors = FcgTheme.colors
    val item = entry.item
    BackupCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        ) {
            Icon(
                imageVector = BackupFormatting.categoryIcon(
                    when {
                        item.mimeType?.startsWith("image/") == true -> com.fcg.core.model.MediaCategory.PHOTO
                        item.mimeType?.startsWith("video/") == true -> com.fcg.core.model.MediaCategory.VIDEO
                        else -> com.fcg.core.model.MediaCategory.FILE
                    },
                ),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(FcgDimens.iconSize),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 2,
                )
                BackupMetaLine(
                    "${BackupFormatting.formatBytes(item.sizeBytes)} · ${
                        item.mimeType ?: "Unknown MIME type"
                    }",
                )
            }
        }
        val preflightText = entry.result ?: PreflightPresentation.label(entry.preflight)
        val detail = PreflightPresentation.detail(entry.preflight)
        val isBlocked = entry.preflight is PreflightOutcome.Blocked && entry.result == null
        val isReady = entry.isReady
        Text(
            text = preflightText,
            style = MaterialTheme.typography.labelMedium,
            color = when {
                entry.result?.startsWith("Queued") == true -> colors.success
                entry.result?.startsWith("Not queued") == true -> colors.error
                isBlocked -> colors.error
                isReady -> colors.success
                else -> colors.warning
            },
        )
        if (detail != null && entry.result == null) {
            BackupMetaLine(detail)
        }
        if (entry.resultCategory != null && entry.result != null) {
            BackupMetaLine(entry.resultCategory.userMessage)
        }
    }
}
