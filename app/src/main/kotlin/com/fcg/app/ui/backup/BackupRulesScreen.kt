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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.model.BackupRule
import com.fcg.core.model.BackupRuleId
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.model.StableIds

@Composable
fun BackupRulesScreen(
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
    var editorOpen by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<BackupRule?>(null) }
    var pendingEnable by remember { mutableStateOf<BackupRule?>(null) }
    var pendingDelete by remember { mutableStateOf<BackupRule?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = FcgDimens.screenPaddingCompact, vertical = FcgDimens.sm),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
    ) {
        Text(
            text = "Automatic backup rules",
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        BackupBanner(
            text = "Automatic backup is off by default. A rule runs only after you explicitly enable and confirm it. Newly discovered media can match an enabled rule; existing media is included only when the rule opts in and you confirm it.",
            icon = FcgIcons.Info,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    editingRule = null
                    editorOpen = true
                },
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text("New rule") }
            OutlinedButton(
                onClick = callbacks.onRefreshRules,
                enabled = !state.rulesLoading,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) {
                Icon(FcgIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Refresh", modifier = Modifier.padding(start = FcgDimens.xs))
            }
        }
        BackupCard {
            Text(
                text = "Existing media opt-in",
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = "Runs the confirmed enabled rules once over the current local catalogue. Rules that did not opt into existing media are skipped.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted,
            )
            OutlinedButton(
                onClick = callbacks.onRunExistingMediaOptIn,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text("Run existing-media opt-in now") }
        }

        if (state.rulesLoading && state.rules.isEmpty()) {
            BackupLoading("Loading backup rules…")
        } else if (state.rules.isEmpty()) {
            BackupEmptyState(
                icon = FcgIcons.Check,
                title = "No backup rules",
                body = "Create a rule to describe which folders, categories and network conditions allow automatic backup. Nothing is uploaded until a rule is enabled and confirmed.",
            )
        } else {
            for (rule in state.rules) {
                RuleCard(
                    rule = rule,
                    folders = state.folders,
                    onEdit = {
                        editingRule = rule
                        editorOpen = true
                    },
                    onToggle = { enable ->
                        if (enable) {
                            pendingEnable = rule
                        } else {
                            callbacks.onSetRuleEnabled(rule.id, false, false)
                        }
                    },
                    onDelete = { pendingDelete = rule },
                )
            }
        }
        Text(
            text = "Rules never bypass original-file limits. If an original exceeds a verified destination limit or is unsupported, the item fails with a truthful reason and is never compressed, split or transcoded.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )
    }

    if (editorOpen) {
        RuleEditorSheet(
            initialRule = editingRule,
            folders = state.folders,
            onDismiss = { editorOpen = false },
            onSave = { rule ->
                editorOpen = false
                callbacks.onSaveRule(rule, rule.enabled)
            },
        )
    }

    pendingEnable?.let { rule ->
        AlertDialog(
            onDismissRequest = { pendingEnable = null },
            title = { Text("Enable automatic backup rule?") },
            text = {
                Text(
                    buildString {
                        append("“${rule.name}” will automatically queue matching media for backup using ${BackupFormatting.networkPolicyLabel(rule.networkPolicy).lowercase()}.")
                        if (rule.includeExistingMedia) {
                            append(" It also opts into existing matching media in the current catalogue.")
                        } else {
                            append(" Existing media is not included because this rule does not opt in.")
                        }
                        if (rule.includeHidden) append(" Hidden local items are included.")
                        append(" Originals are uploaded unchanged.")
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingEnable = null
                        callbacks.onSetRuleEnabled(rule.id, true, true)
                    },
                ) { Text("Enable rule") }
            },
            dismissButton = {
                TextButton(onClick = { pendingEnable = null }) { Text("Cancel") }
            },
        )
    }

    pendingDelete?.let { rule ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete backup rule?") },
            text = {
                Text("This removes the rule “${rule.name}” and turns off its automatic backup. Already queued items, remote backups and local media are not deleted.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        callbacks.onDeleteRule(rule.id)
                    },
                ) { Text("Delete rule") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun RuleCard(
    rule: BackupRule,
    folders: List<com.fcg.core.model.LocalFolderSummary>,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val colors = FcgTheme.colors
    val folderNames = folders.associate { it.folderId to (it.folderName ?: "Unknown folder") }
    BackupCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        ) {
            Icon(
                imageVector = if (rule.enabled) FcgIcons.Check else FcgIcons.CloudBackup,
                contentDescription = null,
                tint = if (rule.enabled) colors.success else colors.onSurfaceMuted,
                modifier = Modifier.size(FcgDimens.iconSize),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = rule.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                Text(
                    text = if (rule.enabled) "Enabled · confirmed" else "Off",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (rule.enabled) colors.success else colors.onSurfaceMuted,
                )
            }
            Switch(
                checked = rule.enabled,
                onCheckedChange = onToggle,
            )
        }
        BackupMetaLine(
            "Categories: ${rule.categories.sortedBy { it.ordinal }.joinToString(", ") { BackupFormatting.categoryLabel(it) }}",
        )
        BackupMetaLine(
            "Folders: ${
                if (rule.folderIds.isEmpty()) "All folders" else rule.folderIds.joinToString(", ") { id -> folderNames[id] ?: "Folder $id" }
            }",
        )
        if (rule.excludedFolderIds.isNotEmpty()) {
            BackupMetaLine(
                "Excluded folders: ${rule.excludedFolderIds.joinToString(", ") { id -> folderNames[id] ?: "Folder $id" }}",
            )
        }
        BackupMetaLine(
            "Network: ${BackupFormatting.networkPolicyLabel(rule.networkPolicy)}${if (rule.chargingOnly) " · charging only" else ""}",
        )
        BackupMetaLine(
            "Existing media opt-in: ${if (rule.includeExistingMedia) "Yes" else "No"} · Hidden media: ${if (rule.includeHidden) "Yes" else "No"}",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
            OutlinedButton(
                onClick = onEdit,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text("Edit") }
            OutlinedButton(
                onClick = onDelete,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text("Delete") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RuleEditorSheet(
    initialRule: BackupRule?,
    folders: List<com.fcg.core.model.LocalFolderSummary>,
    onDismiss: () -> Unit,
    onSave: (BackupRule) -> Unit,
) {
    val colors = FcgTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val initialKey = initialRule?.id?.value ?: "new"
    var name by remember(initialKey) { mutableStateOf(initialRule?.name.orEmpty()) }
    var categories by remember(initialKey) {
        mutableStateOf(initialRule?.categories ?: setOf(MediaCategory.PHOTO, MediaCategory.VIDEO))
    }
    var includedFolders by remember(initialKey) { mutableStateOf(initialRule?.folderIds ?: emptySet()) }
    var excludedFolders by remember(initialKey) { mutableStateOf(initialRule?.excludedFolderIds ?: emptySet()) }
    var networkPolicy by remember(initialKey) {
        mutableStateOf(initialRule?.networkPolicy ?: NetworkPolicy.WIFI_ONLY)
    }
    var chargingOnly by remember(initialKey) { mutableStateOf(initialRule?.chargingOnly ?: false) }
    var includeExisting by remember(initialKey) { mutableStateOf(initialRule?.includeExistingMedia ?: false) }
    var includeHidden by remember(initialKey) { mutableStateOf(initialRule?.includeHidden ?: false) }
    var enabled by remember(initialKey) { mutableStateOf(initialRule?.enabled ?: false) }
    var enabledChanged by remember(initialKey) { mutableStateOf(false) }
    var acknowledged by remember(initialKey) { mutableStateOf(initialRule?.enabled == true) }

    val needsFreshConfirmation = enabled && (initialRule?.enabled != true || enabledChanged)
    val canSave = name.isNotBlank() &&
        categories.isNotEmpty() &&
        (!needsFreshConfirmation || acknowledged)
    val namedFolders = folders.filter { it.folderId != null }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
                Text(
                    text = if (initialRule == null) "New backup rule" else "Edit backup rule",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                IconButton(onClick = onDismiss) {
                    Icon(FcgIcons.Close, contentDescription = "Close rule editor")
                }
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(80) },
                label = { Text("Rule name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                text = "Categories",
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            for (category in MediaCategory.entries) {
                ToggleRow(
                    title = BackupFormatting.categoryLabel(category),
                    checked = category in categories,
                    onCheckedChange = { checked ->
                        categories = if (checked) categories + category else categories - category
                    },
                )
            }
            if (categories.isEmpty()) {
                Text(
                    text = "Select at least one media category.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }

            Text(
                text = "Folders to include (optional)",
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = if (includedFolders.isEmpty()) {
                    "No folder restriction: all folders match this rule."
                } else {
                    "Only selected folders match this rule."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted,
            )
            if (namedFolders.isEmpty()) {
                BackupMetaLine("No folder metadata is available in the local catalogue yet.")
            } else {
                for (folder in namedFolders) {
                    val folderId = folder.folderId ?: continue
                    val label = "${folder.folderName ?: "Unknown folder"} (${folder.totalCount})"
                    ToggleRow(
                        title = label,
                        checked = folderId in includedFolders,
                        onCheckedChange = { checked ->
                            includedFolders = if (checked) includedFolders + folderId else includedFolders - folderId
                            if (checked) excludedFolders = excludedFolders - folderId
                        },
                    )
                    ToggleRow(
                        title = "Exclude: $label",
                        checked = folderId in excludedFolders,
                        onCheckedChange = { checked ->
                            excludedFolders = if (checked) excludedFolders + folderId else excludedFolders - folderId
                            if (checked) includedFolders = includedFolders - folderId
                        },
                    )
                }
            }

            NetworkPolicyChooser(
                policy = networkPolicy,
                chargingOnly = chargingOnly,
                onPolicyChange = { networkPolicy = it },
                onChargingChange = { chargingOnly = it },
            )

            ToggleRow(
                title = "Include existing media",
                subtitle = "Opt in to matching items already in the local catalogue when the rule is enabled or run. Requires explicit confirmation.",
                checked = includeExisting,
                onCheckedChange = { includeExisting = it },
            )
            ToggleRow(
                title = "Include hidden local items",
                subtitle = "Hidden items remain hidden in Local Gallery but can be backed up by this rule.",
                checked = includeHidden,
                onCheckedChange = { includeHidden = it },
            )
            ToggleRow(
                title = "Enable this rule",
                subtitle = "Automatic backup is off unless this is enabled and confirmed.",
                checked = enabled,
                onCheckedChange = { checked ->
                    if (checked != enabled) {
                        enabled = checked
                        enabledChanged = true
                        acknowledged = false
                    }
                },
            )
            if (needsFreshConfirmation) {
                BackupBanner(
                    text = "Confirm: this rule will automatically queue matching media for backup, including newly discovered media. Nothing is backed up by visibility alone without this confirmation.",
                    icon = FcgIcons.Warning,
                    containerColor = colors.warningContainer,
                    contentColor = colors.onSemanticContainer,
                )
                ToggleRow(
                    title = "I confirm enabling automatic backup for this rule",
                    checked = acknowledged,
                    onCheckedChange = { acknowledged = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs, Alignment.End),
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                ) { Text("Cancel") }
                Button(
                    onClick = {
                        val now = System.currentTimeMillis()
                        val id: BackupRuleId = initialRule?.id ?: StableIds.backupRuleId(name.trim(), now)
                        val rule = BackupRule(
                            id = id,
                            name = name.trim(),
                            folderIds = includedFolders,
                            categories = categories,
                            excludedFolderIds = excludedFolders,
                            networkPolicy = networkPolicy,
                            chargingOnly = chargingOnly,
                            includeExistingMedia = includeExisting,
                            includeHidden = includeHidden,
                            enabled = enabled,
                            confirmedAtMillis = when {
                                enabled -> initialRule?.confirmedAtMillis ?: now
                                else -> initialRule?.confirmedAtMillis
                            },
                            createdAtMillis = initialRule?.createdAtMillis ?: now,
                            updatedAtMillis = now,
                        )
                        onSave(rule)
                    },
                    enabled = canSave && name.isNotBlank() && categories.isNotEmpty(),
                    modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                ) { Text("Save rule") }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
) {
    val colors = FcgTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                onValueChange = onCheckedChange,
                role = Role.Checkbox,
            )
            .padding(horizontal = FcgDimens.xxs, vertical = FcgDimens.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceMuted,
                )
            }
        }
    }
}
