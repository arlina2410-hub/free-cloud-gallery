package com.fcg.app.ui.backup

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.data.CacheEntryState
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteBackupStatus

@Composable
fun BackupGalleryScreen(
    state: BackupUiState,
    callbacks: BackupCallbacks,
    modifier: Modifier = Modifier,
    nowMillis: () -> Long = { System.currentTimeMillis() },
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
    BackedUpGalleryContent(state = state, callbacks = callbacks, modifier = modifier, nowMillis = nowMillis)
}

@Composable
private fun BackedUpGalleryContent(
    state: BackupUiState,
    callbacks: BackupCallbacks,
    modifier: Modifier,
    nowMillis: () -> Long,
) {
    val colors = FcgTheme.colors
    var dateMenuOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var confirmDeleteId by remember { mutableStateOf<RemoteBackupId?>(null) }
    val now = remember { nowMillis() }
    val filtered = remember(state.confirmedBackups, state.backupQuery, now) {
        BackupGalleryQuerying.apply(state.confirmedBackups, state.backupQuery, now)
    }
    val details = state.detailsBackup

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = FcgDimens.lg),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.xs),
    ) {
        item(key = "gallery-header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FcgDimens.screenPaddingCompact),
                verticalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Confirmed backups",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = "${state.confirmedBackups.size} item(s) confirmed by Telegram · ${filtered.size} shown",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceMuted,
                        )
                    }
                    OutlinedButton(
                        onClick = { callbacks.onSetBackupSelectionMode(!state.backupSelectionMode) },
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) {
                        Text(if (state.backupSelectionMode) "Done" else "Select")
                    }
                    IconButton(
                        onClick = callbacks.onRefreshGallery,
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(FcgIcons.Refresh, contentDescription = "Refresh Backup Gallery")
                    }
                    IconButton(
                        onClick = callbacks.onLockGallery,
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(FcgIcons.Lock, contentDescription = "Lock Backup Gallery")
                    }
                }
                BackupMetaLine("Only confirmed remote records appear here. Backups stay protected by your device screen lock and relock on background or idle timeout.")

                OutlinedTextField(
                    value = state.backupQuery.search,
                    onValueChange = callbacks.onBackupSearchChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Search confirmed backups") },
                    leadingIcon = { Icon(FcgIcons.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.backupQuery.search.isNotEmpty()) {
                            IconButton(onClick = { callbacks.onBackupSearchChange("") }) {
                                Icon(FcgIcons.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                ) {
                    for (category in BackupCategoryFilter.entries) {
                        FilterChip(
                            selected = state.backupQuery.category == category,
                            onClick = { callbacks.onSetBackupCategory(category) },
                            label = { Text(category.label) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        OutlinedButton(
                            onClick = { dateMenuOpen = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
                        ) {
                            Text("Date: ${state.backupQuery.dateFilter.label}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(
                            expanded = dateMenuOpen,
                            onDismissRequest = { dateMenuOpen = false },
                        ) {
                            for (filter in BackupDateFilter.entries) {
                                DropdownMenuItem(
                                    text = { Text(filter.label) },
                                    onClick = {
                                        dateMenuOpen = false
                                        callbacks.onSetBackupDateFilter(filter)
                                    },
                                )
                            }
                        }
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        OutlinedButton(
                            onClick = { sortMenuOpen = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
                        ) {
                            Text("Sort: ${state.backupQuery.sort.label}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(
                            expanded = sortMenuOpen,
                            onDismissRequest = { sortMenuOpen = false },
                        ) {
                            for (sort in BackupSort.entries) {
                                DropdownMenuItem(
                                    text = { Text(sort.label) },
                                    onClick = {
                                        sortMenuOpen = false
                                        callbacks.onSetBackupSort(sort)
                                    },
                                )
                            }
                        }
                    }
                }
                if (state.backupQuery.hasActiveFilters) {
                    TextButton(
                        onClick = callbacks.onClearBackupFilters,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) { Text("Clear search and filters") }
                }
            }
        }

        if (state.selectedBackupIds.isNotEmpty()) {
            item(key = "selection-bar") {
                Surface(
                    color = colors.backupContainer,
                    contentColor = colors.onBackupContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FcgDimens.screenPaddingCompact),
                ) {
                    Column(
                        modifier = Modifier.padding(FcgDimens.sm),
                        verticalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                    ) {
                        Text(
                            text = "${state.selectedBackupIds.size} backup(s) selected",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
                            Button(
                                onClick = { callbacks.onPrepareRestore(state.selectedBackupIds.toList()) },
                                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                            ) { Text("Restore selected") }
                            OutlinedButton(
                                onClick = callbacks.onClearBackupSelection,
                                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                            ) { Text("Clear selection") }
                        }
                    }
                }
            }
        }

        if (state.backupGalleryLoading && !state.backupGalleryLoadedOnce) {
            item(key = "loading") { BackupLoading("Loading confirmed backups…") }
        } else if (state.confirmedBackups.isEmpty()) {
            item(key = "empty") {
                BackupEmptyState(
                    icon = FcgIcons.CloudUpload,
                    title = "No confirmed backups yet",
                    body = "A backup appears here only after Telegram accepts the upload and FCG saves the remote reference. Pending, failed or unconfirmed uploads are never shown as backed up.",
                )
            }
        } else if (filtered.isEmpty()) {
            item(key = "no-match") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    BackupEmptyState(
                        icon = FcgIcons.Search,
                        title = "No confirmed backups match your filters",
                        body = "Try a different filename, category or date range.",
                    )
                    OutlinedButton(
                        onClick = callbacks.onClearBackupFilters,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) { Text("Clear filters") }
                }
            }
        } else {
            items(filtered, key = { it.record.id.value }) { item ->
                BackupGalleryRow(
                    item = item,
                    selectionMode = state.backupSelectionMode,
                    selected = item.record.id in state.selectedBackupIds,
                    cached = state.cacheStates[item.record.id] is CacheEntryState.Cached,
                    modifier = Modifier.padding(horizontal = FcgDimens.screenPaddingCompact),
                    onOpenDetails = { callbacks.onOpenBackupDetails(item.record.id) },
                    onToggleSelect = { callbacks.onToggleBackupSelected(item.record.id) },
                )
            }
        }
    }

    if (details != null) {
        BackupDetailsSheet(
            item = details,
            state = state,
            callbacks = callbacks,
            onRequestDelete = {
                confirmDeleteId = details.record.id
                callbacks.onCloseBackupDetails()
            },
        )
    }

    confirmDeleteId?.let { id ->
        val record = state.confirmedBackups.firstOrNull { it.record.id == id }?.record
        AlertDialog(
            onDismissRequest = { confirmDeleteId = null },
            title = { Text("Delete Telegram remote copy?") },
            text = {
                Text(
                    buildString {
                        record?.let { append("“${it.originalDisplayName}”\n\n") }
                        append("This queues deletion of only the Telegram remote copy. Your local files, hidden state and app cache are not deleted. The remote record becomes deleted and cannot be treated as backed up.")
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteId = null
                        callbacks.onDeleteRemoteCopy(id)
                    },
                ) { Text("Delete remote copy") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteId = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun BackupGalleryRow(
    item: BackupGalleryItem,
    selectionMode: Boolean,
    selected: Boolean,
    cached: Boolean,
    onOpenDetails: () -> Unit,
    onToggleSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val record = item.record
    val stateText = buildString {
        append(record.originalDisplayName)
        append(", ")
        append(BackupFormatting.categoryLabel(item.category))
        append(", ")
        append(BackupFormatting.formatBytes(record.originalSizeBytes))
        append(", ")
        append(item.localRelationLabel)
        append(", Integrity: ")
        append(BackupFormatting.integrityLabel(record.integrity.level))
        if (selectionMode) append(if (selected) ", Selected" else ", Not selected")
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = if (selected) colors.backupContainer else colors.surface,
        contentColor = colors.onSurface,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clickable(
                    role = Role.Button,
                    onClick = { if (selectionMode) onToggleSelect() else onOpenDetails() },
                )
                .semantics(mergeDescendants = true) { contentDescription = stateText }
                .padding(horizontal = FcgDimens.sm, vertical = FcgDimens.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        ) {
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onToggleSelect() },
                )
            } else {
                Icon(
                    imageVector = BackupFormatting.categoryIcon(item.category),
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(FcgDimens.iconSize),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.originalDisplayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${BackupFormatting.categoryLabel(item.category)} · ${BackupFormatting.formatBytes(record.originalSizeBytes)} · ${BackupFormatting.formatDate(record.uploadedAtMillis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceMuted,
                    maxLines = 2,
                )
                Text(
                    text = "${item.localRelationLabel} · ${BackupFormatting.integrityLabel(record.integrity.level)}${if (cached) " · Cached" else ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (record.status == RemoteBackupStatus.CONFIRMED) colors.primary else colors.error,
                    maxLines = 2,
                )
            }
            if (!selectionMode) {
                IconButton(onClick = onOpenDetails) {
                    Icon(FcgIcons.MoreVert, contentDescription = "Backup details for ${record.originalDisplayName}")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackupDetailsSheet(
    item: BackupGalleryItem,
    state: BackupUiState,
    callbacks: BackupCallbacks,
    onRequestDelete: () -> Unit,
) {
    val colors = FcgTheme.colors
    val record = item.record
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cacheState = state.cacheStates[record.id]
    val destinationName = state.destinations.firstOrNull { it.id == record.destinationId }?.displayName
        ?: record.destinationId.value
    ModalBottomSheet(
        onDismissRequest = callbacks.onCloseBackupDetails,
        sheetState = sheetState,
        containerColor = colors.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = FcgDimens.md)
                .padding(bottom = FcgDimens.lg),
            verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            ) {
                Icon(
                    imageVector = BackupFormatting.categoryIcon(item.category),
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(FcgDimens.iconSize),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = record.originalDisplayName,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = "Confirmed remote backup",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.success,
                    )
                }
                IconButton(onClick = callbacks.onCloseBackupDetails) {
                    Icon(FcgIcons.Close, contentDescription = "Close backup details")
                }
            }
            BackupCard(containerColor = colors.surfaceContainer) {
                BackupMetaLine("Category: ${BackupFormatting.categoryLabel(item.category)}")
                BackupMetaLine("Original size: ${BackupFormatting.formatBytes(record.originalSizeBytes)}")
                BackupMetaLine("MIME type: ${record.originalMimeType ?: "Unknown"}")
                BackupMetaLine("Capture date: ${BackupFormatting.formatDateTime(record.originalCaptureDateMillis)}")
                BackupMetaLine("Uploaded: ${BackupFormatting.formatDateTime(record.uploadedAtMillis)}")
                BackupMetaLine("Confirmed: ${BackupFormatting.formatDateTime(record.confirmedAtMillis)}")
                BackupMetaLine("Destination: $destinationName")
                BackupMetaLine("Integrity: ${BackupFormatting.integrityLabel(record.integrity.level)}")
                BackupMetaLine("Integrity verified: ${BackupFormatting.formatDateTime(record.integrity.verifiedAtMillis)}")
                record.integrity.detail?.takeIf { it.isNotBlank() }?.let {
                    BackupMetaLine("Integrity detail: $it")
                }
                BackupMetaLine("Local relationship: ${item.localRelationLabel}")
                BackupMetaLine("Remote message reference: ${record.remoteReference.remoteMessageId}")
                BackupMetaLine("Remote file reference: ${record.remoteReference.remoteFileReference ?: "Not reported"}")
                BackupMetaLine("Cache: ${cacheStateLabel(cacheState)}")
            }
            BackupBanner(
                text = "The local copy and Telegram copy are separate. Hiding affects Local Gallery visibility; deleting a local file never deletes the Telegram copy; deleting the Telegram copy never deletes local files.",
                icon = FcgIcons.Info,
            )
            Button(
                onClick = { callbacks.onOpenRemoteViewer(record.id) },
                modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
            ) { Text("View remote copy") }
            OutlinedButton(
                onClick = { callbacks.onPrepareRestore(listOf(record.id)) },
                modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
            ) { Text("Restore…") }
            OutlinedButton(
                onClick = { callbacks.onVerifyRemote(record.id) },
                modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
            ) { Text("Verify remote copy") }
            if (cacheState is CacheEntryState.Cached) {
                OutlinedButton(
                    onClick = { callbacks.onEvictCachedBackup(record.id) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
                ) { Text("Remove from app cache") }
            }
            OutlinedButton(
                onClick = onRequestDelete,
                modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
            ) {
                Icon(FcgIcons.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Delete Telegram remote copy…", modifier = Modifier.padding(start = FcgDimens.xs))
            }
            Text(
                text = "Delete remote copy removes only the Telegram message copy. It is queued on Wi-Fi/Ethernet and requires confirmation.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted,
            )
        }
    }
}

fun cacheStateLabel(state: CacheEntryState?): String = when (state) {
    null, CacheEntryState.NotCached -> "Not cached"
    is CacheEntryState.Downloading -> buildString {
        append("Downloading original (")
        append(BackupFormatting.formatBytes(state.bytesDownloaded))
        state.totalBytes?.let { append(" of ${BackupFormatting.formatBytes(it)}") }
        append(")")
    }
    is CacheEntryState.Cached ->
        "Cached · ${BackupFormatting.formatBytes(state.sizeBytes)} · ${BackupFormatting.formatDateTime(state.cachedAtMillis)}"
    is CacheEntryState.Failed -> "Cache download failed: ${state.category.userMessage}"
    CacheEntryState.Cancelled -> "Cache download cancelled"
}
