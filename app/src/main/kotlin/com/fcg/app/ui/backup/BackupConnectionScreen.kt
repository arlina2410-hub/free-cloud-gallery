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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import com.fcg.app.platform.BackupAuthUiState
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.telegramapi.AuthFlowState

@Composable
fun BackupConnectionScreen(
    auth: AuthUiState,
    callbacks: BackupCallbacks,
    modifier: Modifier = Modifier,
    gate: BackupAuthUiState = BackupAuthUiState(),
) {
    if (!gate.isUnlocked) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = FcgDimens.sm),
        ) {
            LockedBackupGatePanel(
                gate = gate,
                onUnlock = callbacks.onUnlockGallery,
            )
        }
        return
    }
    val colors = FcgTheme.colors
    // Sensitive inputs are intentionally transient Compose state: never ViewModel state, never
    // rememberSaveable, never logged. Leaving the screen or locking the Backup Gallery clears
    // them because the unlocked branch no longer composes these remember slots.
    var phone by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var emailCode by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmLogout by remember { mutableStateOf(false) }

    LaunchedEffect(auth.state) {
        phone = ""
        email = ""
        emailCode = ""
        code = ""
        password = ""
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = FcgDimens.screenPaddingCompact, vertical = FcgDimens.sm),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
    ) {
        BackupBanner(
            text = "Telegram backup is optional and user-controlled. FCG is not affiliated with or endorsed by Telegram. Photos and videos stay in Local Gallery without connecting an account.",
            icon = FcgIcons.Info,
        )

        BackupCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.sm),
            ) {
                Icon(
                    imageVector = BackupFormatting.authStateIcon(auth.state),
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(FcgDimens.iconSize),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Telegram connection",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = BackupFormatting.authStateLabel(auth.state),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.primary,
                    )
                }
                if (auth.refreshing || auth.submitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                }
            }
            Text(
                text = BackupFormatting.authStateDescription(auth.state),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
            )
            auth.accountRef?.takeIf { it.isNotBlank() }?.let { account ->
                BackupMetaLine("Account reference: $account")
            }
            auth.safeDetail?.takeIf { it.isNotBlank() }?.let { detail ->
                BackupMetaLine("Detail: $detail")
            }
            auth.error?.takeIf { it.isNotBlank() }?.let { error ->
                BackupErrorBanner(error)
            }
        }

        when (auth.state) {
            AuthFlowState.DISCONNECTED,
            AuthFlowState.SESSION_EXPIRED,
            AuthFlowState.SESSION_REVOKED,
            AuthFlowState.CANCELLED,
            -> {
                Button(
                    onClick = callbacks.onBeginAuthorization,
                    enabled = !auth.submitting && !auth.refreshing,
                    modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
                ) {
                    Text(
                        when (auth.state) {
                            AuthFlowState.SESSION_EXPIRED,
                            AuthFlowState.SESSION_REVOKED,
                            -> "Reconnect Telegram"
                            else -> "Connect Telegram"
                        },
                    )
                }
            }

            AuthFlowState.WAITING_PHONE_NUMBER -> {
                BackupCard {
                    Text(
                        text = "Phone number",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { phone = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Telegram phone number") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        enabled = !auth.submitting,
                    )
                    Text(
                        text = "The number is passed directly to the configured Telegram gateway and is not stored by FCG's UI, state, logs or saved instance state.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
                        Button(
                            onClick = { callbacks.onSubmitPhoneNumber(phone) },
                            enabled = !auth.submitting && phone.isNotBlank(),
                        ) { Text("Continue") }
                        OutlinedButton(
                            onClick = callbacks.onCancelAuthorization,
                            enabled = !auth.submitting,
                        ) { Text("Cancel") }
                    }
                }
            }

            AuthFlowState.WAITING_EMAIL_ADDRESS -> {
                BackupCard {
                    Text(
                        text = "Email address",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Email address") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        enabled = !auth.submitting,
                    )
                    Text(
                        text = "The email address is transient input only. It is never logged, saved or placed in UI state.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
                        Button(
                            onClick = { callbacks.onSubmitEmailAddress(email) },
                            enabled = !auth.submitting && email.isNotBlank(),
                        ) { Text("Continue") }
                        OutlinedButton(
                            onClick = callbacks.onCancelAuthorization,
                            enabled = !auth.submitting,
                        ) { Text("Cancel") }
                    }
                }
            }

            AuthFlowState.WAITING_EMAIL_CODE -> {
                BackupCard {
                    Text(
                        text = "Email verification code",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    OutlinedTextField(
                        value = emailCode,
                        onValueChange = { emailCode = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Code from email") },
                        enabled = !auth.submitting,
                    )
                    Text(
                        text = "The code is transient input only. It is never logged, saved or placed in UI state.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
                        Button(
                            onClick = { callbacks.onSubmitEmailCode(emailCode) },
                            enabled = !auth.submitting && emailCode.isNotBlank(),
                        ) { Text("Verify") }
                        OutlinedButton(
                            onClick = callbacks.onCancelAuthorization,
                            enabled = !auth.submitting,
                        ) { Text("Cancel") }
                    }
                }
            }

            AuthFlowState.WAITING_CODE -> {
                BackupCard {
                    Text(
                        text = "Verification code",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Code from Telegram") },
                        enabled = !auth.submitting,
                    )
                    Text(
                        text = "The code is transient input only. It is never logged, saved or placed in UI state.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
                        Button(
                            onClick = { callbacks.onSubmitVerificationCode(code) },
                            enabled = !auth.submitting && code.isNotBlank(),
                        ) { Text("Verify") }
                        OutlinedButton(
                            onClick = callbacks.onCancelAuthorization,
                            enabled = !auth.submitting,
                        ) { Text("Cancel") }
                    }
                }
            }

            AuthFlowState.WAITING_PASSWORD -> {
                BackupCard {
                    Text(
                        text = "Two-step verification",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Telegram password") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        enabled = !auth.submitting,
                    )
                    Text(
                        text = "The password is transient input only. It is never logged, saved or placed in UI state.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
                        Button(
                            onClick = { callbacks.onSubmitPassword(password) },
                            enabled = !auth.submitting && password.isNotBlank(),
                        ) { Text("Submit password") }
                        OutlinedButton(
                            onClick = callbacks.onCancelAuthorization,
                            enabled = !auth.submitting,
                        ) { Text("Cancel") }
                    }
                }
            }

            AuthFlowState.CONNECTED -> {
                BackupCard {
                    Text(
                        text = "Connected locally",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Disconnecting removes only FCG's local Telegram session. Remote backups and local media are not deleted.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted,
                    )
                    OutlinedButton(
                        onClick = { confirmLogout = true },
                        enabled = !auth.submitting,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) {
                        Text("Disconnect locally…")
                    }
                }
            }

            AuthFlowState.UNAVAILABLE -> {
                val detail = auth.safeDetail?.takeIf { it.isNotBlank() }
                val isUnconfiguredOrInitializing = detail == null ||
                    detail.contains("not configured", ignoreCase = true) ||
                    detail.contains("not initialized", ignoreCase = true) ||
                    detail.contains("initializing", ignoreCase = true)
                BackupBanner(
                    text = if (isUnconfiguredOrInitializing) {
                        "This build has no usable Telegram credentials or gateway. Connection stays unavailable and no upload can be queued until a configured integration is provided."
                    } else {
                        detail
                    },
                    icon = FcgIcons.Warning,
                    containerColor = colors.warningContainer,
                    contentColor = colors.onSemanticContainer,
                )
                if (!isUnconfiguredOrInitializing) {
                    OutlinedButton(
                        onClick = callbacks.onCancelAuthorization,
                        enabled = !auth.submitting,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) {
                        Text("Reset sign-in")
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = callbacks.onRefreshAuth,
                enabled = !auth.refreshing && !auth.submitting,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) {
                Icon(FcgIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Refresh status", modifier = Modifier.padding(start = FcgDimens.xs))
            }
        }
        Text(
            text = "Telegram storage limits depend on Telegram's current service, your account and the chosen destination. FCG does not promise unlimited storage, does not require Telegram Premium for ordinary operation and never compresses or splits originals to fit a limit.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("Disconnect Telegram locally?") },
            text = {
                Text("FCG will remove its local session. Existing Telegram backups are not deleted and local files are untouched.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmLogout = false
                        callbacks.onLogout()
                    },
                ) { Text("Disconnect") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text("Cancel") }
            },
        )
    }
}
