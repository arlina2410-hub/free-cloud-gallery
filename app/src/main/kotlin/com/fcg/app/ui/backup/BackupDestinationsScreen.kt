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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.model.BackupDestination
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationSelectionPolicy

/** Pure eligibility check matching DestinationSelectionPolicy for truthful button states. */
object DestinationEligibility {
    fun isEligible(destination: BackupDestination): Boolean =
        DestinationSelectionPolicy.validate(
            kind = destination.kind,
            membershipConfirmed = destination.membershipConfirmed,
            canPost = destination.canPost,
            canUploadOriginal = destination.capabilities.canUploadOriginal,
            availability = destination.availability,
        ).selectable

    fun ineligibilityReason(destination: BackupDestination): String? =
        DestinationSelectionPolicy.validate(
            kind = destination.kind,
            membershipConfirmed = destination.membershipConfirmed,
            canPost = destination.canPost,
            canUploadOriginal = destination.capabilities.canUploadOriginal,
            availability = destination.availability,
        ).reason
}

@Composable
fun BackupDestinationsScreen(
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
            text = "Only supported user-owned destinations are offered: Saved Messages and private channels you can post to. Public or third-party channels are rejected. Verification is checked against the telegram gateway before selection.",
            icon = FcgIcons.Folder,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = callbacks.onRefreshDestinations,
                enabled = !state.destinationsRefreshing,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) {
                if (state.destinationsRefreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(FcgIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Text("Refresh destinations", modifier = Modifier.padding(start = FcgDimens.xs))
            }
        }
        state.destinationsError?.let { BackupErrorBanner(it) }

        if (state.destinationsRefreshing && state.destinations.isEmpty()) {
            BackupLoading("Checking eligible destinations…")
        } else if (state.destinations.isEmpty()) {
            BackupEmptyState(
                icon = FcgIcons.Folder,
                title = "No eligible destination",
                body = "Connect Telegram, then refresh to verify Saved Messages or a private channel you own and can post to. Nothing can be queued until a destination is selected.",
            )
        } else {
            Text(
                text = "${state.destinations.size} destination(s)",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            for (destination in state.destinations) {
                DestinationCard(
                    destination = destination,
                    selecting = state.selectingDestinationId == destination.id.value,
                    onSelect = { callbacks.onSelectDestination(destination.id) },
                )
            }
        }
        Text(
            text = "Storage quantity and message limits depend on Telegram's service, your account and destination. Absent limits are shown as unknown, not unlimited. FCG never compresses, transcodes or splits originals to fit a limit.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )
    }
}

@Composable
private fun DestinationCard(
    destination: BackupDestination,
    selecting: Boolean,
    onSelect: () -> Unit,
) {
    val colors = FcgTheme.colors
    val capabilities = destination.capabilities
    val eligible = DestinationEligibility.isEligible(destination)
    val reason = DestinationEligibility.ineligibilityReason(destination)
    val stateText = "${destination.displayName}, ${BackupFormatting.destinationKindLabel(destination.kind)}, " +
        (if (destination.activeForNewWork) "active for new backups" else "not active") +
        (if (eligible) ", eligible" else ", not eligible")

    BackupCard(
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = stateText
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        ) {
            Icon(
                imageVector = when (destination.kind) {
                    com.fcg.core.model.DestinationKind.SAVED_MESSAGES -> FcgIcons.CloudBackup
                    com.fcg.core.model.DestinationKind.PRIVATE_CHANNEL -> FcgIcons.Folder
                },
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(FcgDimens.iconSize),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = destination.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                Text(
                    text = BackupFormatting.destinationKindLabel(destination.kind),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary,
                )
            }
            if (destination.activeForNewWork) {
                Text(
                    text = "ACTIVE",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.success,
                )
            }
        }
        BackupMetaLine("Provider: ${destination.provider} · Account: ${destination.accountRef}")
        BackupMetaLine("Availability: ${BackupFormatting.destinationAvailabilityLabel(destination.availability)}")
        BackupMetaLine(
            "Membership confirmed: ${yesNo(destination.membershipConfirmed)} · Can post: ${yesNo(destination.canPost)} · History readable: ${yesNo(destination.canReadHistory)}",
        )
        BackupMetaLine(
            "Last verified: ${BackupFormatting.formatDateTime(destination.lastVerifiedAtMillis)}",
        )
        Text(
            text = "Reported capabilities",
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        BackupMetaLine("Upload original: ${yesNo(capabilities.canUploadOriginal)}")
        BackupMetaLine("Download original: ${yesNo(capabilities.canDownloadOriginal)}")
        BackupMetaLine("Enumerate history for recovery: ${yesNo(capabilities.canEnumerateHistory)}")
        BackupMetaLine("Remote delete: ${yesNo(capabilities.canDelete)}")
        BackupMetaLine(
            "Verify remote size: ${yesNo(capabilities.canVerifyRemoteSize)} · Verify SHA-256: ${yesNo(capabilities.canVerifyRemoteSha256)}",
        )
        BackupMetaLine(
            "Maximum upload: ${capabilities.maxUploadBytes?.let { BackupFormatting.formatBytes(it) } ?: "Unknown — not guaranteed unlimited"}",
        )
        BackupMetaLine(
            "Maximum download: ${capabilities.maxDownloadBytes?.let { BackupFormatting.formatBytes(it) } ?: "Unknown — not guaranteed unlimited"}",
        )
        if (!eligible && reason != null) {
            BackupBanner(
                text = "Not eligible for new backups: $reason",
                icon = FcgIcons.Warning,
                containerColor = colors.warningContainer,
                contentColor = colors.onSemanticContainer,
            )
        }
        if (destination.activeForNewWork) {
            Text(
                text = if (destination.canAcceptNewWork) {
                    "Selected for new backups and verified for new work."
                } else {
                    "Selected for new backups, but currently ${
                        BackupFormatting.destinationAvailabilityLabel(destination.availability).lowercase()
                    }; refresh and verify before queueing new work."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted,
            )
        } else {
            OutlinedButton(
                onClick = onSelect,
                enabled = eligible && !selecting,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) {
                if (selecting) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Verifying…", modifier = Modifier.padding(start = FcgDimens.xs))
                } else {
                    Text("Use for new backups")
                }
            }
        }
    }
}

private fun yesNo(value: Boolean): String = if (value) "Yes" else "No"
