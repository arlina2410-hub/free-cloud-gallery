package com.fcg.app.ui.backup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fcg.app.platform.BackupAuthUiState
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationKind
import com.fcg.core.model.IntegrityLevel
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.security.GateState
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.AuthUnavailableReason
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Pure formatting/copy helpers for the Backup surface, kept testable without Android. */
object BackupFormatting {
    private val dateFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy HH:mm", Locale.US)

    fun formatBytes(bytes: Long?): String {
        if (bytes == null) return "Unknown size"
        if (bytes < 0) return "Invalid size"
        if (bytes < 1024L) return "$bytes B"
        val units = listOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble() / 1024.0
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return if (value >= 100.0) {
            String.format(Locale.US, "%.0f %s", value, units[unitIndex])
        } else if (value >= 10.0) {
            String.format(Locale.US, "%.1f %s", value, units[unitIndex])
        } else {
            String.format(Locale.US, "%.2f %s", value, units[unitIndex])
        }
    }

    fun formatDate(millis: Long?, zoneId: ZoneId = ZoneId.systemDefault()): String {
        if (millis == null) return "Unknown date"
        return Instant.ofEpochMilli(millis).atZone(zoneId).format(dateFormatter)
    }

    fun formatDateTime(millis: Long?, zoneId: ZoneId = ZoneId.systemDefault()): String {
        if (millis == null) return "Unknown date"
        return Instant.ofEpochMilli(millis).atZone(zoneId).format(dateTimeFormatter)
    }

    fun networkPolicyLabel(policy: NetworkPolicy): String = when (policy) {
        NetworkPolicy.WIFI_ONLY -> "Wi-Fi / Ethernet only"
        NetworkPolicy.WIFI_AND_MOBILE -> "Wi-Fi, Ethernet or mobile data"
        NetworkPolicy.MOBILE_DATA_DISABLED -> "Mobile data disabled"
    }

    fun networkPolicyDescription(policy: NetworkPolicy): String = when (policy) {
        NetworkPolicy.WIFI_ONLY -> "Transfers wait for an unmetered connection."
        NetworkPolicy.WIFI_AND_MOBILE -> "Transfers may use mobile data."
        NetworkPolicy.MOBILE_DATA_DISABLED -> "Transfers never use mobile data and wait for unmetered connections."
    }

    fun categoryLabel(category: MediaCategory): String = when (category) {
        MediaCategory.PHOTO -> "Photo"
        MediaCategory.VIDEO -> "Video"
        MediaCategory.FILE -> "File"
    }

    @Composable
    fun categoryIcon(category: MediaCategory): ImageVector = when (category) {
        MediaCategory.PHOTO -> FcgIcons.Image
        MediaCategory.VIDEO -> FcgIcons.Movie
        MediaCategory.FILE -> FcgIcons.Description
    }

    fun destinationKindLabel(kind: DestinationKind): String = when (kind) {
        DestinationKind.SAVED_MESSAGES -> "Saved Messages"
        DestinationKind.PRIVATE_CHANNEL -> "Private channel"
    }

    fun destinationAvailabilityLabel(availability: DestinationAvailability): String = when (availability) {
        DestinationAvailability.AVAILABLE -> "Available"
        DestinationAvailability.UNAVAILABLE -> "Unavailable"
        DestinationAvailability.AUTH_REQUIRED -> "Telegram authorization required"
        DestinationAvailability.PERMISSION_DENIED -> "Posting permission denied"
        DestinationAvailability.UNKNOWN -> "Availability not verified"
    }

    fun integrityLabel(level: IntegrityLevel): String = when (level) {
        IntegrityLevel.REMOTE_ACCEPTED -> "Remote accepted (reference saved)"
        IntegrityLevel.SIZE_VERIFIED -> "Size verified"
        IntegrityLevel.SHA256_VERIFIED -> "SHA-256 verified"
    }

    fun authStateLabel(
        state: AuthFlowState,
        unavailableReason: AuthUnavailableReason? = null,
    ): String = when (state) {
        AuthFlowState.DISCONNECTED -> "Not connected"
        AuthFlowState.WAITING_PHONE_NUMBER -> "Waiting for phone number"
        AuthFlowState.WAITING_EMAIL_ADDRESS -> "Waiting for email address"
        AuthFlowState.WAITING_EMAIL_CODE -> "Waiting for email code"
        AuthFlowState.WAITING_CODE -> "Waiting for verification code"
        AuthFlowState.WAITING_PASSWORD -> "Waiting for Telegram password"
        AuthFlowState.CONNECTED -> "Connected"
        AuthFlowState.SESSION_EXPIRED -> "Session expired"
        AuthFlowState.SESSION_REVOKED -> "Session revoked"
        AuthFlowState.CANCELLED -> "Authorization cancelled"
        AuthFlowState.UNAVAILABLE -> when (unavailableReason) {
            AuthUnavailableReason.NOT_CONFIGURED -> "Telegram credentials not configured"
            AuthUnavailableReason.INVALID_CONFIGURATION -> "Telegram configuration invalid"
            AuthUnavailableReason.NOT_INITIALIZED -> "Telegram session not initialized"
            AuthUnavailableReason.INITIALIZING -> "Telegram is initializing"
            AuthUnavailableReason.ACCOUNT_NOT_REGISTERED -> "Telegram account not registered"
            AuthUnavailableReason.QR_CONFIRMATION_REQUIRED -> "Telegram QR confirmation required"
            AuthUnavailableReason.PREMIUM_PURCHASE_REQUIRED -> "Telegram Premium requested"
            AuthUnavailableReason.UNSUPPORTED_STATE, null -> "Telegram integration unavailable"
        }
    }

    fun authStateDescription(
        state: AuthFlowState,
        unavailableReason: AuthUnavailableReason? = null,
    ): String = when (state) {
        AuthFlowState.DISCONNECTED ->
            "No Telegram account is connected. Local Gallery continues to work offline."
        AuthFlowState.WAITING_PHONE_NUMBER ->
            "Enter your Telegram phone number. It is passed directly to the gateway and is not stored by the UI."
        AuthFlowState.WAITING_EMAIL_ADDRESS ->
            "Telegram requested an email address for login verification. It is passed directly to the gateway and is not stored by the UI."
        AuthFlowState.WAITING_EMAIL_CODE ->
            "Enter the verification code Telegram sent to your email address. The code is transient and never logged or saved."
        AuthFlowState.WAITING_CODE ->
            "Enter the verification code Telegram sent you. The code is transient and never logged or saved."
        AuthFlowState.WAITING_PASSWORD ->
            "Telegram requested two-step verification. The password is transient and never logged or saved."
        AuthFlowState.CONNECTED ->
            "Telegram authorization is active. Backups still happen only for explicit manual selections or confirmed enabled rules."
        AuthFlowState.SESSION_EXPIRED ->
            "The Telegram session expired. Reconnect before creating new backups or using remote actions."
        AuthFlowState.SESSION_REVOKED ->
            "The Telegram session was revoked. Reconnect to continue; existing remote backups were not deleted."
        AuthFlowState.CANCELLED ->
            "Authorization was cancelled. Nothing was connected or uploaded."
        AuthFlowState.UNAVAILABLE -> when (unavailableReason) {
            AuthUnavailableReason.NOT_CONFIGURED ->
                "This build was compiled without Telegram API credentials. Telegram backup is unavailable and FCG made no network request."
            AuthUnavailableReason.INVALID_CONFIGURATION ->
                "The Telegram API credentials compiled into this build are invalid. Telegram backup is unavailable and FCG made no network request."
            AuthUnavailableReason.NOT_INITIALIZED ->
                "The Telegram session has not been initialized yet. Refresh status to try again."
            AuthUnavailableReason.INITIALIZING ->
                "The Telegram client is still initializing. Wait a moment and refresh status."
            AuthUnavailableReason.ACCOUNT_NOT_REGISTERED ->
                "This phone number is not registered with Telegram. FCG does not create Telegram accounts."
            AuthUnavailableReason.QR_CONFIRMATION_REQUIRED ->
                "Telegram requires QR confirmation on another device, which FCG does not support here. Use phone number sign-in instead."
            AuthUnavailableReason.PREMIUM_PURCHASE_REQUIRED ->
                "Telegram requested a Premium purchase to continue sign-in. FCG does not require or initiate Telegram Premium purchases."
            AuthUnavailableReason.UNSUPPORTED_STATE ->
                "This Telegram authorization step is not supported by FCG."
            null ->
                "No live Telegram integration is configured or available in this build. FCG performs no network request."
        }
    }

    /**
     * A reset only makes sense for a configured TDLib session that stopped at an unsupported or
     * limited authorization step. Builds without credentials and clients still initializing have
     * no local Telegram session to reset.
     */
    fun authUnavailableAllowsReset(
        unavailableReason: AuthUnavailableReason?,
        safeDetail: String?,
    ): Boolean = when (unavailableReason) {
        AuthUnavailableReason.NOT_CONFIGURED,
        AuthUnavailableReason.INVALID_CONFIGURATION,
        AuthUnavailableReason.NOT_INITIALIZED,
        AuthUnavailableReason.INITIALIZING,
        -> false
        AuthUnavailableReason.ACCOUNT_NOT_REGISTERED,
        AuthUnavailableReason.QR_CONFIRMATION_REQUIRED,
        AuthUnavailableReason.PREMIUM_PURCHASE_REQUIRED,
        AuthUnavailableReason.UNSUPPORTED_STATE,
        -> true
        // Legacy gateways without a structured reason can only be judged by whether they gave a
        // concrete detail; a blank status has no established session to reset.
        null -> !safeDetail.isNullOrBlank()
    }

    @Composable
    fun authStateIcon(state: AuthFlowState): ImageVector = when (state) {
        AuthFlowState.CONNECTED -> FcgIcons.Check
        AuthFlowState.WAITING_PHONE_NUMBER,
        AuthFlowState.WAITING_EMAIL_ADDRESS,
        AuthFlowState.WAITING_EMAIL_CODE,
        AuthFlowState.WAITING_CODE,
        AuthFlowState.WAITING_PASSWORD,
        -> FcgIcons.Lock
        AuthFlowState.SESSION_EXPIRED,
        AuthFlowState.SESSION_REVOKED,
        -> FcgIcons.Warning
        AuthFlowState.CANCELLED -> FcgIcons.Close
        AuthFlowState.UNAVAILABLE -> FcgIcons.CloudOff
        AuthFlowState.DISCONNECTED -> FcgIcons.CloudOff
    }

    fun gateMessage(gate: BackupAuthUiState): String? {
        if (gate.isUnlocked) return null
        return when (gate.gateState) {
            GateState.LOCKED ->
                "Unlock with your device screen lock to view confirmed backups. Backup Gallery starts locked and relocks when FCG is backgrounded or idle."
            GateState.LOCKED_OUT ->
                "Too many failed attempts. Try again in ${((gate.lockoutRemainingMillis + 999L) / 1000L).coerceAtLeast(1L)} seconds."
            GateState.PROVIDER_UNAVAILABLE ->
                "Device screen lock with strong biometric or device credential is required. Backup Gallery stays locked."
            GateState.UNLOCKED -> null
        }
    }
}

@Composable
fun BackupSectionTabs(
    selected: BackupSection,
    onSelect: (BackupSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = FcgDimens.sm, vertical = FcgDimens.xxs),
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (section in BackupSection.entries) {
            FilterChip(
                selected = section == selected,
                onClick = { onSelect(section) },
                label = { Text(section.label) },
                leadingIcon = {
                    Icon(
                        imageVector = section.icon(),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
            )
        }
    }
}

@Composable
fun BackupScreenHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = FcgTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = FcgDimens.md, vertical = FcgDimens.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceMuted,
                )
            }
        }
        if (trailing != null) trailing()
    }
}

@Composable
fun BackupCard(
    modifier: Modifier = Modifier,
    containerColor: Color = FcgTheme.colors.surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = FcgTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = containerColor,
        contentColor = colors.onSurface,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(FcgDimens.sm),
            verticalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            content = content,
        )
    }
}

@Composable
fun BackupBanner(
    text: String,
    icon: ImageVector = FcgIcons.Info,
    containerColor: Color = FcgTheme.colors.infoContainer,
    contentColor: Color = FcgTheme.colors.onSemanticContainer,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = containerColor,
        contentColor = contentColor,
        shape = MaterialTheme.shapes.small,
    ) {
        Column(modifier = Modifier.padding(horizontal = FcgDimens.sm, vertical = FcgDimens.xs)) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
            }
            if (actionLabel != null && onAction != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onAction,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) {
                        Text(actionLabel)
                    }
                }
            }
        }
    }
}

@Composable
fun BackupErrorBanner(text: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = FcgTheme.colors
    BackupBanner(
        text = text,
        icon = FcgIcons.Error,
        containerColor = colors.errorContainer,
        contentColor = colors.onErrorContainer,
        modifier = modifier,
    )
}

@Composable
fun BackupSuccessBanner(text: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = FcgTheme.colors
    BackupBanner(
        text = text,
        icon = FcgIcons.Check,
        containerColor = colors.successContainer,
        contentColor = colors.onSemanticContainer,
        modifier = modifier,
    )
}

@Composable
fun BackupEmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(FcgDimens.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .background(colors.surfaceContainer, RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.onSurfaceMuted,
                modifier = Modifier.size(FcgDimens.iconSize),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun BackupLoading(label: String = "Loading…", modifier: Modifier = Modifier) {
    val colors = FcgTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(FcgDimens.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.sm),
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceMuted,
        )
    }
}

@Composable
fun LockedBackupGatePanel(
    gate: BackupAuthUiState,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Backup Gallery is locked",
    scopeNote: String = "Only confirmed remote backups are shown after local authentication. Local Gallery stays independent and available offline.",
) {
    val colors = FcgTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(FcgDimens.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .background(colors.backupContainer, RoundedCornerShape(20.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = FcgIcons.Lock,
                contentDescription = null,
                tint = colors.onBackupContainer,
                modifier = Modifier.size(28.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = BackupFormatting.gateMessage(gate) ?: "",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceMuted,
            textAlign = TextAlign.Center,
        )
        gate.message?.takeIf { it.isNotBlank() }?.let { message ->
            BackupBanner(
                text = message,
                icon = FcgIcons.Warning,
                containerColor = colors.warningContainer,
                contentColor = colors.onSemanticContainer,
            )
        }
        if (gate.authenticating) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                modifier = Modifier.semantics { contentDescription = "Waiting for device authentication" },
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(
                    text = "Waiting for device authentication…",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceMuted,
                )
            }
        } else {
            androidx.compose.material3.Button(
                onClick = onUnlock,
                enabled = gate.gateState != GateState.LOCKED_OUT,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) {
                Text("Unlock Backup Gallery")
            }
        }
        Text(
            text = scopeNote,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun NetworkPolicyChooser(
    policy: NetworkPolicy,
    chargingOnly: Boolean,
    onPolicyChange: (NetworkPolicy) -> Unit,
    onChargingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = FcgTheme.colors
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.xxs),
    ) {
        Text(
            text = "Network policy",
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        for (option in NetworkPolicy.entries) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(
                        selected = policy == option,
                        enabled = enabled,
                        onClick = { onPolicyChange(option) },
                        role = Role.RadioButton,
                    )
                    .padding(horizontal = FcgDimens.xs, vertical = FcgDimens.xxs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            ) {
                RadioButton(
                    selected = policy == option,
                    onClick = null,
                    enabled = enabled,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = BackupFormatting.networkPolicyLabel(option),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                    )
                    Text(
                        text = BackupFormatting.networkPolicyDescription(option),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted,
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = FcgDimens.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Only while charging",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                )
                Text(
                    text = "Transfers wait until the device is charging.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceMuted,
                )
            }
            Switch(
                checked = chargingOnly,
                onCheckedChange = onChargingChange,
                enabled = enabled,
            )
        }
    }
}

@Composable
fun BackupActionRow(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}

@Composable
fun BackupMetaLine(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = FcgTheme.colors.onSurfaceMuted,
        modifier = modifier,
        overflow = TextOverflow.Ellipsis,
        maxLines = 2,
    )
}

@Composable
fun BackupDividerSpacer() {
    Spacer(Modifier.height(FcgDimens.xs))
}

@Composable
fun BackupSelectableCard(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = FcgTheme.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick),
        color = if (selected) colors.backupContainer else colors.surface,
        contentColor = if (selected) colors.onBackupContainer else colors.onSurface,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(FcgDimens.sm),
            verticalArrangement = Arrangement.spacedBy(FcgDimens.xxs),
            content = content,
        )
    }
}
