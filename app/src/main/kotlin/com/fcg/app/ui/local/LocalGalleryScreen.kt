package com.fcg.app.ui.local

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import com.fcg.app.platform.PermissionUiStatus
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import androidx.compose.ui.platform.LocalContext
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalBackupRelation
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaCategory
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalGalleryScreen(
    state: GalleryUiState,
    callbacks: GalleryCallbacks,
    gridLevel: com.fcg.app.platform.GridDensity = com.fcg.app.platform.GridDensity.AUTO,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showFilterSheet by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier.fillMaxSize().background(colors.background)) {
        val widthDp = maxWidth.value.toInt()
        val expanded = GalleryLayout.isExpandedWidth(widthDp)
        val horizontal = if (expanded) FcgDimens.screenPaddingExpanded else FcgDimens.screenPaddingCompact
        val columns = GalleryLayout.columnsFor(widthDp, gridLevel)
        val gutter = if (expanded) FcgDimens.gridGutterExpanded else FcgDimens.gridGutterCompact
        val showSearchRow = !state.selectionMode &&
            state.viewMode == GalleryViewMode.TIMELINE &&
            (showSearch || state.filters.search.isNotEmpty())

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = colors.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                if (state.selectionMode) {
                    SelectionTopBar(
                        state = state,
                        callbacks = callbacks,
                    )
                } else {
                    GalleryTopBar(
                        state = state,
                        callbacks = callbacks,
                        menuOpen = menuOpen,
                        onMenuOpenChange = { menuOpen = it },
                        onToggleSearch = { showSearch = !showSearch },
                        onOpenFilter = { showFilterSheet = true },
                    )
                }
            },
            bottomBar = {
                if (state.selectionMode) {
                    SelectionActionBar(state = state, callbacks = callbacks)
                }
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding(),
            ) {
                if (showSearchRow) {
                    OutlinedTextField(
                        value = state.filters.search,
                        onValueChange = callbacks.onSearchChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = horizontal, vertical = FcgDimens.xxs),
                        singleLine = true,
                        placeholder = { Text("Search filenames and types") },
                        leadingIcon = {
                            Icon(FcgIcons.Search, contentDescription = null)
                        },
                        trailingIcon = {
                            if (state.filters.search.isNotEmpty()) {
                                IconButton(
                                    onClick = { callbacks.onSearchChange("") },
                                    modifier = Modifier.size(FcgDimens.touchTarget),
                                ) {
                                    Icon(FcgIcons.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    )
                }

                if (!state.selectionMode) {
                    GalleryControlsRow(
                        state = state,
                        callbacks = callbacks,
                        horizontal = horizontal,
                    )
                    if (state.viewMode == GalleryViewMode.TIMELINE) {
                        CategoryChipsRow(
                            selected = state.filters.category,
                            onSelect = callbacks.onSelectCategory,
                            horizontal = horizontal,
                        )
                        ActiveFilterChipsRow(
                            state = state,
                            callbacks = callbacks,
                            horizontal = horizontal,
                        )
                    }
                }

                BannersColumn(
                    state = state,
                    callbacks = callbacks,
                    horizontal = horizontal,
                )

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val placeholder = state.placeholder
                    if (placeholder != GalleryPlaceholder.None) {
                        GalleryPlaceholderPanel(
                            placeholder = placeholder,
                            onRequestPermission = callbacks.onRequestPermission,
                            onOpenSettings = callbacks.onOpenSettings,
                            onRefresh = callbacks.onRefresh,
                            onClearFilters = callbacks.onClearFilters,
                            onExitHiddenMode = callbacks.onExitHiddenMode,
                        )
                    } else if (state.viewMode == GalleryViewMode.ALBUMS && !state.isHiddenMode) {
                        AlbumGrid(
                            folders = state.folders,
                            columns = columns,
                            onSelectFolder = { folder ->
                                val folderId = folder.folderId
                                if (folderId == null) {
                                    callbacks.onSetUnknownFolderFilter()
                                } else {
                                    callbacks.onSetFolderFilter(folderId, folder.folderName)
                                }
                            },
                            onRefresh = callbacks.onRefresh,
                        )
                    } else {
                        TimelineGrid(
                            entries = state.entries,
                            sort = state.filters.sort,
                            columns = columns,
                            gutter = gutter,
                            selectionMode = state.selectionMode,
                            selectedIds = state.selectedIds,
                            permissionDenied = state.isDeniedStatus,
                            hasMore = state.hasMore,
                            isLoadingMore = state.isLoadingMore,
                            onTileClick = { id ->
                                if (state.selectionMode) {
                                    callbacks.onToggleSelection(id)
                                } else {
                                    callbacks.onOpenItem(id)
                                }
                            },
                            onTileLongClick = { id ->
                                if (state.selectionMode) {
                                    callbacks.onToggleSelection(id)
                                } else {
                                    callbacks.onEnterSelectionMode(id)
                                }
                            },
                            onLoadNextPage = callbacks.onLoadNextPage,
                        )
                    }
                }
            }
        }
    }

    if (showFilterSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showFilterSheet = false },
            sheetState = sheetState,
            containerColor = colors.surface,
        ) {
            FilterSheetContent(
                filters = state.filters,
                callbacks = callbacks,
                onDone = { showFilterSheet = false },
            )
        }
    }

}

/**
 * Details sheet is hosted at the app overlay level so it can be opened from the grid, viewer and
 * player without being hidden beneath full-screen surfaces.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalDetailsSheet(
    state: GalleryUiState,
    callbacks: GalleryCallbacks,
) {
    val detailsEntry = state.detailsEntry ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = callbacks.onCloseDetails,
        sheetState = sheetState,
        containerColor = FcgTheme.colors.surface,
    ) {
        DetailsSheetContent(
            entry = detailsEntry,
            permissionDenied = state.isDeniedStatus,
            callbacks = callbacks,
        )
    }
}

@Composable
private fun GalleryTopBar(
    state: GalleryUiState,
    callbacks: GalleryCallbacks,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    onToggleSearch: () -> Unit,
    onOpenFilter: () -> Unit,
) {
    val colors = FcgTheme.colors
    val albumsMode = state.viewMode == GalleryViewMode.ALBUMS && !state.isHiddenMode
    Surface(color = colors.surface, contentColor = colors.onSurface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = 56.dp)
                .padding(horizontal = FcgDimens.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (state.isHiddenMode) "Hidden items" else "Local Gallery",
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = FcgDimens.sm),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!albumsMode) {
                TopBarIconButton(
                    icon = FcgIcons.Search,
                    description = "Search local media",
                    onClick = onToggleSearch,
                )
                TopBarIconButton(
                    icon = FcgIcons.FilterList,
                    description = "Filter and sort",
                    onClick = onOpenFilter,
                )
            }
            Box {
                TopBarIconButton(
                    icon = FcgIcons.MoreVert,
                    description = "More options",
                    onClick = { onMenuOpenChange(true) },
                )
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { onMenuOpenChange(false) },
                    containerColor = colors.surface,
                ) {
                    DropdownMenuItem(
                        text = { Text("Select items") },
                        leadingIcon = { Icon(FcgIcons.Checklist, contentDescription = null) },
                        enabled = !state.isDeniedStatus,
                        onClick = {
                            onMenuOpenChange(false)
                            callbacks.onEnterSelectionMode(null)
                        },
                    )
                    if (!state.isHiddenMode) {
                        DropdownMenuItem(
                            text = { Text("Hidden items") },
                            leadingIcon = { Icon(FcgIcons.VisibilityOff, contentDescription = null) },
                            onClick = {
                                onMenuOpenChange(false)
                                callbacks.onEnterHiddenMode()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Refresh") },
                        leadingIcon = { Icon(FcgIcons.Refresh, contentDescription = null) },
                        onClick = {
                            onMenuOpenChange(false)
                            callbacks.onRefresh()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TopBarIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val colors = FcgTheme.colors
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(FcgDimens.touchTarget),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) colors.onSurface else colors.onSurfaceMuted.copy(alpha = 0.45f),
            modifier = Modifier.size(FcgDimens.iconSize),
        )
    }
}

@Composable
private fun SelectionTopBar(
    state: GalleryUiState,
    callbacks: GalleryCallbacks,
) {
    val colors = FcgTheme.colors
    val count = state.selectedIds.size
    val allSelected = state.entries.isNotEmpty() && state.selectedIds.size >= state.entries.size
    Surface(color = colors.surface, contentColor = colors.onSurface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = 56.dp)
                .padding(horizontal = FcgDimens.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TopBarIconButton(
                icon = FcgIcons.Close,
                description = "Exit selection mode",
                onClick = callbacks.onExitSelectionMode,
            )
            Text(
                text = "$count selected",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            if (count == 1) {
                val singleId = state.selectedIds.first()
                TopBarIconButton(
                    icon = FcgIcons.Info,
                    description = "Selected item details",
                    onClick = { callbacks.onOpenDetails(singleId) },
                )
            }
            TextButton(
                onClick = callbacks.onSelectAllLoaded,
                enabled = !allSelected,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) {
                Text("Select all")
            }
        }
    }
}

@Composable
private fun SelectionActionBar(
    state: GalleryUiState,
    callbacks: GalleryCallbacks,
) {
    val colors = FcgTheme.colors
    val count = state.selectedIds.size
    val enabled = count > 0
    val unhide = state.isHiddenMode
    Surface(color = colors.surface, contentColor = colors.onSurface, shadowElevation = 0.dp) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FcgDimens.xs, vertical = FcgDimens.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SelectionActionButton(
                    icon = FcgIcons.Share,
                    label = "Share",
                    enabled = enabled,
                    onClick = callbacks.onShareSelected,
                    modifier = Modifier.weight(1f),
                )
                SelectionActionButton(
                    icon = if (unhide) FcgIcons.Visibility else FcgIcons.VisibilityOff,
                    label = if (unhide) "Unhide" else "Hide",
                    enabled = enabled,
                    onClick = { callbacks.onHideSelected(unhide) },
                    modifier = Modifier.weight(1f),
                )
                SelectionActionButton(
                    icon = FcgIcons.CloudUpload,
                    label = "Back up",
                    enabled = enabled,
                    onClick = { callbacks.onBackupSelected(state.selectedIds) },
                    modifier = Modifier.weight(1f),
                )
                SelectionActionButton(
                    icon = FcgIcons.Delete,
                    label = "Delete local",
                    enabled = enabled,
                    destructive = true,
                    onClick = callbacks.onOpenDeleteDialog,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SelectionActionButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
) {
    val colors = FcgTheme.colors
    val tint = when {
        !enabled -> colors.onSurfaceMuted.copy(alpha = 0.45f)
        destructive -> colors.error
        else -> colors.onSurface
    }
    Column(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(FcgDimens.iconSize),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GalleryControlsRow(
    state: GalleryUiState,
    callbacks: GalleryCallbacks,
    horizontal: androidx.compose.ui.unit.Dp,
) {
    val colors = FcgTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontal, vertical = FcgDimens.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
    ) {
        if (!state.isHiddenMode) {
            ViewModeToggle(
                current = state.viewMode,
                onSelect = callbacks.onSetViewMode,
            )
        } else {
            Text(
                text = "Hidden",
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceMuted,
            )
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = when {
                !state.isLoadedOnce || state.isLoading -> "Loading…"
                state.totalCount == 1 -> "1 item"
                else -> String.format(Locale.US, "%,d items", state.totalCount)
            },
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceMuted,
            modifier = Modifier.semantics {
                stateDescription = if (state.totalCount == 1) "1 item" else "${state.totalCount} items"
            },
        )
    }
}

@Composable
private fun ViewModeToggle(
    current: GalleryViewMode,
    onSelect: (GalleryViewMode) -> Unit,
) {
    val colors = FcgTheme.colors
    Row(
        modifier = Modifier
            .background(colors.surfaceContainer, RoundedCornerShape(8.dp))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        ViewModeTab(
            label = "Timeline",
            icon = FcgIcons.Schedule,
            selected = current == GalleryViewMode.TIMELINE,
            onClick = { onSelect(GalleryViewMode.TIMELINE) },
        )
        ViewModeTab(
            label = "Albums",
            icon = FcgIcons.GridView,
            selected = current == GalleryViewMode.ALBUMS,
            onClick = { onSelect(GalleryViewMode.ALBUMS) },
        )
    }
}

@Composable
private fun ViewModeTab(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = FcgTheme.colors
    val container = if (selected) colors.primaryContainer else Color.Transparent
    val content = if (selected) colors.onPrimaryContainer else colors.onSurfaceMuted
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics {
                this.selected = selected
                stateDescription = if (selected) "Selected" else "Not selected"
            }
            .background(container, RoundedCornerShape(6.dp))
            .padding(horizontal = FcgDimens.sm, vertical = FcgDimens.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xxs),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = content,
        )
    }
}

@Composable
private fun CategoryChipsRow(
    selected: MediaCategory?,
    onSelect: (MediaCategory?) -> Unit,
    horizontal: androidx.compose.ui.unit.Dp,
) {
    val options = listOf(
        null to "All",
        MediaCategory.PHOTO to "Photos",
        MediaCategory.VIDEO to "Videos",
        MediaCategory.FILE to "Files",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = horizontal),
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((category, label) in options) {
            FilterChip(
                selected = selected == category,
                onClick = { onSelect(category) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
private fun ActiveFilterChipsRow(
    state: GalleryUiState,
    callbacks: GalleryCallbacks,
    horizontal: androidx.compose.ui.unit.Dp,
) {
    val filters = state.filters
    val hasFolder = filters.folderId != null || filters.unknownFolderOnly
    val hasDate = filters.datePreset != DateFilterPreset.ANY
    if (!hasFolder && !hasDate) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = horizontal, vertical = FcgDimens.xxs),
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasFolder) {
            val name = filters.folderName?.takeIf { it.isNotBlank() }
                ?: if (filters.unknownFolderOnly) "Unknown folder" else "Selected folder"
            FilterChip(
                selected = true,
                onClick = callbacks.onClearFolderFilter,
                label = { Text("Folder: $name") },
                trailingIcon = {
                    Icon(
                        imageVector = FcgIcons.Close,
                        contentDescription = "Remove folder filter",
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
        }
        if (hasDate) {
            FilterChip(
                selected = true,
                onClick = { callbacks.onSetDatePreset(DateFilterPreset.ANY) },
                label = { Text("Date: ${datePresetLabel(filters.datePreset)}") },
                trailingIcon = {
                    Icon(
                        imageVector = FcgIcons.Close,
                        contentDescription = "Remove date filter",
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
        }
        if (filters.search.isNotBlank()) {
            FilterChip(
                selected = true,
                onClick = { callbacks.onSearchChange("") },
                label = { Text("Search: ${filters.search}") },
                trailingIcon = {
                    Icon(
                        imageVector = FcgIcons.Close,
                        contentDescription = "Clear search",
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
        }
    }
}

private fun datePresetLabel(preset: DateFilterPreset): String = when (preset) {
    DateFilterPreset.ANY -> "Any time"
    DateFilterPreset.LAST_7_DAYS -> "Last 7 days"
    DateFilterPreset.LAST_30_DAYS -> "Last 30 days"
    DateFilterPreset.LAST_12_MONTHS -> "Last 12 months"
    DateFilterPreset.UNKNOWN_DATE -> "Unknown date"
}

@Composable
private fun BannersColumn(
    state: GalleryUiState,
    callbacks: GalleryCallbacks,
    horizontal: androidx.compose.ui.unit.Dp,
) {
    val colors = FcgTheme.colors
    val hasHiddenBanner = state.isHiddenMode && state.entries.isNotEmpty()
    val hasPartialBanner = state.permissionStatus == PermissionUiStatus.PARTIAL &&
        state.entries.isNotEmpty()
    val hasDeniedBanner = state.isDeniedStatus && state.entries.isNotEmpty()
    val hasFailedBanner = state.discovery.failed && state.entries.isNotEmpty()
    val hasFailureCountBanner = !state.discovery.failed &&
        state.discovery.failures > 0 && state.entries.isNotEmpty()
    val hasScanningBanner = state.discovery.isScanning && state.entries.isNotEmpty()
    if (!hasHiddenBanner && !hasPartialBanner && !hasDeniedBanner && !hasFailedBanner &&
        !hasFailureCountBanner && !hasScanningBanner
    ) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontal, vertical = FcgDimens.xxs),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.xs),
    ) {
        if (hasHiddenBanner) {
            InfoBanner(
                icon = FcgIcons.VisibilityOff,
                text = "Hidden items are listed here. Hiding does not delete local files or any Telegram backup.",
                containerColor = colors.infoContainer,
                contentColor = colors.onSemanticContainer,
                actionLabel = "Back to gallery",
                onAction = callbacks.onExitHiddenMode,
            )
        }
        if (hasPartialBanner) {
            InfoBanner(
                icon = FcgIcons.Info,
                text = "You allowed access to selected photos and videos only.",
                containerColor = colors.infoContainer,
                contentColor = colors.onSemanticContainer,
                actionLabel = "Manage selection",
                onAction = callbacks.onRequestPermission,
                secondaryActionLabel = "Open Android settings",
                onSecondaryAction = callbacks.onOpenSettings,
            )
        }
        if (hasDeniedBanner) {
            val permanent = state.permissionStatus == PermissionUiStatus.DENIED_PERMANENT
            InfoBanner(
                icon = FcgIcons.Lock,
                text = "Media access is off. Showing items indexed earlier; some files may be unavailable.",
                containerColor = colors.errorContainer,
                contentColor = colors.onSemanticContainer,
                actionLabel = if (permanent) "Open Android settings" else "Allow access",
                onAction = if (permanent) callbacks.onOpenSettings else callbacks.onRequestPermission,
                secondaryActionLabel = "Refresh",
                onSecondaryAction = callbacks.onRefresh,
            )
        }
        if (hasFailedBanner) {
            InfoBanner(
                icon = FcgIcons.Warning,
                text = "Local media couldn't be refreshed. Showing previously loaded items.",
                containerColor = colors.warningContainer,
                contentColor = colors.onSemanticContainer,
                actionLabel = "Refresh",
                onAction = callbacks.onRefresh,
            )
        } else if (hasFailureCountBanner) {
            InfoBanner(
                icon = FcgIcons.Warning,
                text = "${state.discovery.failures} item(s) couldn't be read. Your library may be incomplete.",
                containerColor = colors.warningContainer,
                contentColor = colors.onSemanticContainer,
                actionLabel = "Refresh",
                onAction = callbacks.onRefresh,
            )
        }
        if (hasScanningBanner) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(FcgDimens.xxs),
            ) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.primary,
                    trackColor = colors.surfaceContainer,
                )
                Text(
                    text = "Scanning local media…",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceMuted,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheetContent(
    filters: GalleryFilters,
    callbacks: GalleryCallbacks,
    onDone: () -> Unit,
) {
    val colors = FcgTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = FcgDimens.lg)
            .padding(bottom = FcgDimens.lg),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
    ) {
        Text(
            text = "Filter & sort",
            style = MaterialTheme.typography.headlineSmall,
            color = colors.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        FilterSectionTitle("Media type")
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        ) {
            val options = listOf(
                null to "All",
                MediaCategory.PHOTO to "Photos",
                MediaCategory.VIDEO to "Videos",
                MediaCategory.FILE to "Files",
            )
            for ((category, label) in options) {
                FilterChip(
                    selected = filters.category == category,
                    onClick = { callbacks.onSelectCategory(category) },
                    label = { Text(label) },
                )
            }
        }
        FilterSectionTitle("Date")
        Column(verticalArrangement = Arrangement.spacedBy(FcgDimens.xxs)) {
            val presets = listOf(
                DateFilterPreset.ANY to "Any time",
                DateFilterPreset.LAST_7_DAYS to "Last 7 days",
                DateFilterPreset.LAST_30_DAYS to "Last 30 days",
                DateFilterPreset.LAST_12_MONTHS to "Last 12 months",
                DateFilterPreset.UNKNOWN_DATE to "Unknown date",
            )
            for (chunk in presets.chunked(2)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                ) {
                    for ((preset, label) in chunk) {
                        FilterChip(
                            selected = filters.datePreset == preset,
                            onClick = { callbacks.onSetDatePreset(preset) },
                            label = { Text(label) },
                        )
                    }
                }
            }
            Text(
                text = "Date groups and filters use capture date when available, otherwise the modified date.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted,
            )
        }
        FilterSectionTitle("Sort by")
        Column(verticalArrangement = Arrangement.spacedBy(FcgDimens.xxs)) {
            val sorts = listOf(
                com.fcg.core.model.LocalMediaSort.NEWEST_FIRST to "Newest first",
                com.fcg.core.model.LocalMediaSort.OLDEST_FIRST to "Oldest first",
                com.fcg.core.model.LocalMediaSort.NAME_ASC to "Name A–Z",
                com.fcg.core.model.LocalMediaSort.NAME_DESC to "Name Z–A",
            )
            for (chunk in sorts.chunked(2)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                ) {
                    for ((sort, label) in chunk) {
                        FilterChip(
                            selected = filters.sort == sort,
                            onClick = { callbacks.onSetSort(sort) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        }
        FilterSectionTitle("Folder")
        val folderActive = filters.folderId != null || filters.unknownFolderOnly
        if (folderActive) {
            val folderName = filters.folderName?.takeIf { it.isNotBlank() }
                ?: if (filters.unknownFolderOnly) "Unknown folder" else "Selected folder"
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            ) {
                Text(
                    text = folderName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = callbacks.onClearFolderFilter,
                    modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                ) { Text("Remove folder filter") }
            }
        } else {
            Text(
                text = "Open Albums to choose a folder.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs, Alignment.End),
        ) {
            TextButton(
                onClick = callbacks.onClearFilters,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text("Clear all") }
            Button(
                onClick = onDone,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text("Done") }
        }
    }
}

@Composable
private fun FilterSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = FcgTheme.colors.onSurface,
        modifier = Modifier.padding(top = FcgDimens.xs).semantics { heading() },
    )
}

@Composable
private fun DetailsSheetContent(
    entry: LocalMediaEntryUi,
    permissionDenied: Boolean,
    callbacks: GalleryCallbacks,
) {
    val colors = FcgTheme.colors
    val item = entry.item
    val usable = entry.isAccessible && !permissionDenied
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = FcgDimens.lg)
            .padding(bottom = FcgDimens.lg),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                Row(
                    modifier = Modifier.padding(top = FcgDimens.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                ) {
                    Text(
                        text = GalleryFormatting.categoryLabel(item.category),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted,
                    )
                    RelationBadge(relation = entry.relation, compact = false)
                }
            }
            TopBarIconButton(
                icon = FcgIcons.Close,
                description = "Close details",
                onClick = callbacks.onCloseDetails,
            )
        }

        if (permissionDenied) {
            InfoBanner(
                icon = FcgIcons.Lock,
                text = "Media access is off. Allow access to open or share local files.",
                containerColor = colors.errorContainer,
                contentColor = colors.onSemanticContainer,
            )
        } else if (!entry.isAccessible) {
            InfoBanner(
                icon = FcgIcons.Warning,
                text = "This file is not currently accessible: ${GalleryFormatting.accessLabel(item.accessState)}. You can refresh to check again.",
                containerColor = colors.warningContainer,
                contentColor = colors.onSemanticContainer,
                actionLabel = "Refresh",
                onAction = callbacks.onRefresh,
            )
        }

        Column {
            MetadataRow("Type", item.mimeType?.takeIf { it.isNotBlank() } ?: GalleryFormatting.categoryLabel(item.category))
            MetadataRow("Size", GalleryFormatting.fileSize(item.sizeBytes))
            if (item.category != MediaCategory.FILE) {
                MetadataRow("Dimensions", GalleryFormatting.dimensions(item.width, item.height) ?: "Unknown")
            }
            if (item.category == MediaCategory.VIDEO) {
                MetadataRow("Duration", item.durationMs?.let(GalleryFormatting::duration) ?: "Unknown")
            }
            val date = GalleryDateGrouping.effectiveDate(item)
            MetadataRow(
                GalleryFormatting.dateBasisLabel(item),
                GalleryFormatting.dateTime(date) ?: "Date unknown",
            )
            MetadataRow(
                "Folder",
                item.folderName?.takeIf { it.isNotBlank() }
                    ?: if (item.folderId == null) "Unknown folder" else "Unnamed folder",
            )
            MetadataRow("Source", sourceLabel(item.sourceKind))
            MetadataRow("Local status", GalleryFormatting.accessLabel(item.accessState))
            MetadataRow("Visibility", if (item.hidden) "Hidden from Local Gallery" else "Visible in Local Gallery")
        }

        Column(verticalArrangement = Arrangement.spacedBy(FcgDimens.xxs)) {
            Text(
                text = "Backup status",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            ) {
                RelationBadge(relation = entry.relation, compact = false)
            }
            Text(
                text = RelationCopy.description(entry.relation),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted,
            )
            Text(
                text = "Telegram backup is optional and is not set up in this build.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
            if (usable && item.category != MediaCategory.FILE) {
                Button(
                    onClick = { callbacks.onOpenItem(item.id) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
                ) {
                    Icon(FcgIcons.PlayArrowFill, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(FcgDimens.xs))
                    Text(if (item.category == MediaCategory.VIDEO) "Play video" else "Open photo")
                }
            }
            OutlinedButton(
                onClick = { callbacks.onShareItem(item.id) },
                modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
            ) {
                Icon(FcgIcons.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(FcgDimens.xs))
                Text("Share")
            }
            OutlinedButton(
                onClick = { callbacks.onSetItemHidden(item.id, !item.hidden) },
                modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
            ) {
                Icon(
                    imageVector = if (item.hidden) FcgIcons.Visibility else FcgIcons.VisibilityOff,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(FcgDimens.xs))
                Text(if (item.hidden) "Unhide" else "Hide")
            }
            Button(
                onClick = { callbacks.onRequestDeleteItem(item.id) },
                modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.errorContainer,
                    contentColor = colors.onErrorContainer,
                ),
            ) {
                Icon(FcgIcons.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(FcgDimens.xs))
                Text("Delete local copy")
            }
            Text(
                text = "Deleting removes the local copy only. Any Telegram backup is not affected.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted,
            )
        }
        TextButton(
            onClick = callbacks.onCloseDetails,
            modifier = Modifier.fillMaxWidth().heightIn(min = FcgDimens.touchTarget),
        ) { Text("Close") }
    }
}

private fun sourceLabel(kind: LocalSourceKind): String = when (kind) {
    LocalSourceKind.MEDIASTORE -> "Android MediaStore"
    LocalSourceKind.SAF -> "SAF folder"
    LocalSourceKind.PICKER -> "System picker"
    LocalSourceKind.OTHER -> "Other local source"
}

@Composable
fun LocalDeleteConfirmDialog(
    count: Int,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = FcgTheme.colors
    val singular = count <= 1
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = colors.surface,
        title = {
            Text(if (singular) "Delete local file?" else "Delete $count local files?")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
                Text(
                    text = if (singular) {
                        "The local copy will be deleted from this device and removed from FCG's local catalogue. Android will ask you to confirm the file deletion."
                    } else {
                        "The selected local copies will be deleted from this device and removed from FCG's local catalogue. Android will ask you to confirm the file deletion."
                    },
                )
                Text(
                    text = "Any Telegram backup is unaffected and will not be deleted. This cannot be undone for the local copy.",
                    fontWeight = FontWeight.Medium,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
            ) {
                Text(if (singular) "Delete local copy" else "Delete $count local copies")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text("Cancel") }
        },
    )
}
