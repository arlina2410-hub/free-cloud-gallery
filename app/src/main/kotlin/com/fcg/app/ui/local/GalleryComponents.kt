package com.fcg.app.ui.local

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import com.fcg.app.platform.PermissionUiStatus
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.model.LocalBackupRelation
import com.fcg.core.model.LocalFolderSummary
import com.fcg.core.model.LocalMediaSort
import com.fcg.core.model.MediaCategory

@Composable
fun relationColors(relation: LocalBackupRelation): Pair<Color, Color> {
    val colors = FcgTheme.colors
    return when (relation) {
        LocalBackupRelation.NOT_BACKED_UP -> colors.surfaceContainer to colors.onSurfaceMuted
        LocalBackupRelation.BACKED_UP -> colors.successContainer to colors.success
        LocalBackupRelation.LOCAL_CHANGED -> colors.warningContainer to colors.warning
        LocalBackupRelation.REMOTE_UNAVAILABLE -> colors.errorContainer to colors.error
    }
}

@Composable
fun relationIcon(relation: LocalBackupRelation): ImageVector {
    val context = LocalContext.current
    return when (relation) {
        LocalBackupRelation.NOT_BACKED_UP -> FcgIcons.CloudUpload
        LocalBackupRelation.BACKED_UP -> FcgIcons.Check
        LocalBackupRelation.LOCAL_CHANGED -> FcgIcons.Warning
        LocalBackupRelation.REMOTE_UNAVAILABLE -> FcgIcons.Image
    }
}

/** Icon + text badge; state never relies on color alone. */
@Composable
fun RelationBadge(
    relation: LocalBackupRelation,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val (container, content) = relationColors(relation)
    val label = if (compact) RelationCopy.shortLabel(relation) else RelationCopy.label(relation)
    Surface(
        modifier = modifier,
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(6.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (compact) 4.dp else 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = relationIcon(relation),
                contentDescription = null,
                modifier = Modifier.size(if (compact) 12.dp else 16.dp),
            )
            Text(
                text = label,
                style = if (compact) {
                    MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 13.sp)
                } else {
                    MaterialTheme.typography.labelLarge
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Info/state banner with icon+text and optional actions. */
@Composable
fun InfoBanner(
    icon: ImageVector,
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = containerColor,
        contentColor = contentColor,
        shape = MaterialTheme.shapes.small,
    ) {
        Column(Modifier.padding(horizontal = FcgDimens.sm, vertical = FcgDimens.xs)) {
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
            if (actionLabel != null && onAction != null || secondaryActionLabel != null && onSecondaryAction != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (secondaryActionLabel != null && onSecondaryAction != null) {
                        TextButton(
                            onClick = onSecondaryAction,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(secondaryActionLabel) }
                    }
                    if (actionLabel != null && onAction != null) {
                        TextButton(
                            onClick = onAction,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(actionLabel) }
                    }
                }
            }
        }
    }
}

@Composable
fun MediaTile(
    entry: LocalMediaEntryUi,
    selectionMode: Boolean,
    selected: Boolean,
    permissionDenied: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val item = entry.item
    val usable = entry.isAccessible && !permissionDenied
    val stateText = buildString {
        append(item.displayName)
        append(", ")
        append(GalleryFormatting.categoryLabel(item.category))
        append(", ")
        append(if (permissionDenied) "Media access is off" else GalleryFormatting.accessLabel(item.accessState))
        append(", Backup status: ")
        append(RelationCopy.label(entry.relation))
        if (selectionMode) {
            append(if (selected) ", Selected" else ", Not selected")
        }
    }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(FcgDimens.thumbnailRadius))
            .background(colors.surfaceContainer)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = "Select item",
                role = Role.Button,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = stateText
                if (selectionMode) {
                    this.selected = selected
                    stateDescription = if (selected) "Selected" else "Not selected"
                }
            },
    ) {
        when {
            !usable -> ThumbnailPlaceholder(
                icon = if (permissionDenied) FcgIcons.Lock else FcgIcons.Image,
                label = if (permissionDenied) "Access off" else "Unavailable",
            )
            item.category == MediaCategory.FILE -> ThumbnailPlaceholder(
                icon = FcgIcons.Description,
                label = "File",
            )
            else -> {
                val uri = item.contentUri
                if (uri.isNullOrBlank()) {
                    ThumbnailPlaceholder(icon = FcgIcons.Image, label = "Unavailable")
                } else {
                    val context = LocalContext.current
                    val request = remember(uri) {
                        ImageRequest.Builder(context).data(uri).build()
                    }
                    SubcomposeAsyncImage(
                        model = request,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        loading = {
                            ThumbnailPlaceholder(
                                icon = if (item.category == MediaCategory.VIDEO) FcgIcons.Movie else FcgIcons.Image,
                                label = null,
                            )
                        },
                        error = {
                            ThumbnailPlaceholder(icon = FcgIcons.Image, label = "Unavailable")
                        },
                    )
                    if (item.category == MediaCategory.VIDEO) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(36.dp)
                                .background(colors.surface.copy(alpha = 0.86f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = FcgIcons.PlayArrowFill,
                                contentDescription = null,
                                tint = colors.onSurface,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }

        if (usable && item.category == MediaCategory.VIDEO && item.durationMs != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp),
                color = Color.Black.copy(alpha = 0.68f),
                contentColor = Color.White,
                shape = RoundedCornerShape(4.dp),
            ) {
                Text(
                    text = GalleryFormatting.duration(item.durationMs),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }

        RelationBadge(
            relation = entry.relation,
            compact = true,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(4.dp),
        )

        if (selectionMode && usable) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(if (selected) colors.primary else colors.surface.copy(alpha = 0.9f))
                    .border(1.5.dp, if (selected) colors.primary else colors.onSurfaceMuted, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = FcgIcons.Check,
                        contentDescription = null,
                        tint = colors.onPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThumbnailPlaceholder(icon: ImageVector, label: String?) {
    val colors = FcgTheme.colors
    Column(
        modifier = Modifier.fillMaxSize().padding(6.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.onSurfaceMuted,
            modifier = Modifier.size(FcgDimens.thumbnailIconSize),
        )
        if (label != null) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
                color = colors.onSurfaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun DateSectionHeader(row: GalleryGridRow.Header) {
    val colors = FcgTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = FcgDimens.xs, bottom = FcgDimens.xxs)
            .semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
    ) {
        Text(
            text = row.label,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
        )
        Text(
            text = if (row.count == 1) "1 item" else "${row.count} items",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceMuted,
        )
    }
}

@Composable
fun TimelineGrid(
    entries: List<LocalMediaEntryUi>,
    sort: LocalMediaSort,
    columns: Int,
    gutter: androidx.compose.ui.unit.Dp,
    selectionMode: Boolean,
    selectedIds: Set<com.fcg.core.model.LocalMediaId>,
    permissionDenied: Boolean,
    hasMore: Boolean,
    isLoadingMore: Boolean,
    onTileClick: (com.fcg.core.model.LocalMediaId) -> Unit,
    onTileLongClick: (com.fcg.core.model.LocalMediaId) -> Unit,
    onLoadNextPage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val rows = remember(entries, sort) { GalleryDateGrouping.rows(entries, sort) }
    val gridState = rememberLazyGridState()
    val nearEnd by remember(rows.size, columns) {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            // D-08: auto-load when the last visible item is within ~3 screens of the end.
            last >= rows.size - (3 * columns).coerceAtLeast(6)
        }
    }
    LaunchedEffect(nearEnd, hasMore, isLoadingMore, rows.size) {
        if (nearEnd && hasMore && !isLoadingMore) onLoadNextPage()
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = gridState,
        modifier = modifier.fillMaxSize(),
        // P2.4 §5.3: photo wall is edge-to-edge — 0 outer padding, 2 dp gutters.
        contentPadding = PaddingValues(0.dp),
        horizontalArrangement = Arrangement.spacedBy(gutter),
        verticalArrangement = Arrangement.spacedBy(gutter),
    ) {
        items(
            count = rows.size,
            key = { index -> rows[index].key },
            span = { index ->
                if (rows[index] is GalleryGridRow.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1)
            },
        ) { index ->
            when (val row = rows[index]) {
                is GalleryGridRow.Header -> DateSectionHeader(row)
                is GalleryGridRow.Media -> {
                    val id = row.entry.item.id
                    MediaTile(
                        entry = row.entry,
                        selectionMode = selectionMode,
                        selected = id in selectedIds,
                        permissionDenied = permissionDenied,
                        onClick = { onTileClick(id) },
                        onLongClick = { onTileLongClick(id) },
                    )
                }
            }
        }
        if (isLoadingMore) {
            // D-08 / §9.1: seamless paging — 1 row of real placeholder tiles, no visible control.
            items(
                count = columns,
                key = { i -> "footer:placeholder:$i" },
                contentType = { "placeholder" },
                span = { GridItemSpan(1) },
            ) { index ->
                val isLastRowOdd = (rows.size + index) % 2 == 0
                Box(
                    modifier = Modifier
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(FcgDimens.thumbnailRadius))
                        .background(colors.surfaceContainer),
                ) {
                    if (isLastRowOdd) {
                        Icon(
                            imageVector = FcgIcons.Image,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant.copy(alpha = 0.35f),
                            modifier = Modifier.align(Alignment.Center).size(24.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FolderTile(
    folder: LocalFolderSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val name = folder.folderName?.takeIf { it.isNotBlank() }
        ?: if (folder.folderId == null) "Unknown folder" else "Unnamed folder"
    val itemsLabel = if (folder.totalCount == 1) "1 item" else "${folder.totalCount} items"
    val breakdown = buildString {
        append(name)
        append(", ")
        append(itemsLabel)
        append(": ")
        append("${folder.photoCount} photos, ${folder.videoCount} videos, ${folder.fileCount} files")
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FcgDimens.thumbnailRadius))
            .background(colors.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = breakdown }
            .padding(FcgDimens.md),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.xs),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(colors.surface, MaterialTheme.shapes.small),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = FcgIcons.Folder,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(FcgDimens.iconSize),
            )
        }
        Text(
            text = name,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = itemsLabel,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )
        if (folder.photoCount > 0 || folder.videoCount > 0 || folder.fileCount > 0) {
            Text(
                text = "${folder.photoCount} photos · ${folder.videoCount} videos · ${folder.fileCount} files",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun AlbumGrid(
    folders: List<LocalFolderSummary>,
    columns: Int,
    onSelectFolder: (LocalFolderSummary) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (folders.isEmpty()) {
        Box(
            modifier = modifier.fillMaxSize().padding(FcgDimens.lg),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
            ) {
                Icon(
                    imageVector = FcgIcons.Folder,
                    contentDescription = null,
                    tint = FcgTheme.colors.onSurfaceMuted,
                    modifier = Modifier.size(FcgDimens.thumbnailIconSize),
                )
                Text(
                    text = "No folders to show yet",
                    style = MaterialTheme.typography.titleMedium,
                    color = FcgTheme.colors.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Folders appear here once local media is discovered.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FcgTheme.colors.onSurfaceMuted,
                    textAlign = TextAlign.Center,
                )
                Button(onClick = onRefresh, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Refresh")
                }
            }
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = FcgDimens.screenPaddingCompact,
                end = FcgDimens.screenPaddingCompact,
                top = FcgDimens.xs,
                bottom = FcgDimens.lg,
            ),
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            verticalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        ) {
            items(folders, key = { it.folderId ?: "folder:unknown" }) { folder ->
                FolderTile(folder = folder, onClick = { onSelectFolder(folder) })
            }
        }
    }
}

@Composable
fun GalleryPlaceholderPanel(
    placeholder: GalleryPlaceholder,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefresh: () -> Unit,
    onClearFilters: () -> Unit,
    onExitHiddenMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    data class PanelCopy(
        val icon: ImageVector,
        val title: String,
        val body: String,
        val primaryLabel: String?,
        val primaryAction: (() -> Unit)?,
        val secondaryLabel: String? = null,
        val secondaryAction: (() -> Unit)? = null,
        val tertiaryLabel: String? = null,
        val tertiaryAction: (() -> Unit)? = null,
    )

    val copy: PanelCopy? = when (placeholder) {
        GalleryPlaceholder.None -> null
        GalleryPlaceholder.Loading -> PanelCopy(
            icon = FcgIcons.PhotoLibrary,
            title = "Loading local media…",
            body = "Reading media already on this device. Nothing is uploaded.",
            primaryLabel = null,
            primaryAction = null,
        )
        is GalleryPlaceholder.PermissionRequired -> when (placeholder.status) {
            PermissionUiStatus.DENIED_PERMANENT -> PanelCopy(
                icon = FcgIcons.Lock,
                title = "Media access is off",
                body = "Android is not showing the permission prompt anymore. Open FCG's app settings, allow photo and video access, then return here. No media is uploaded.",
                primaryLabel = "Open Android settings",
                primaryAction = onOpenSettings,
                secondaryLabel = "Refresh",
                secondaryAction = onRefresh,
            )
            PermissionUiStatus.UNKNOWN -> PanelCopy(
                icon = FcgIcons.Lock,
                title = "Checking media access",
                body = "FCG could not confirm media access yet. You can allow access or refresh to check again.",
                primaryLabel = "Allow access",
                primaryAction = onRequestPermission,
                secondaryLabel = "Open Android settings",
                secondaryAction = onOpenSettings,
                tertiaryLabel = "Refresh",
                tertiaryAction = onRefresh,
            )
            else -> PanelCopy(
                icon = FcgIcons.Image,
                title = "See your photos and videos",
                body = "Allow FCG to read photos and videos on this device. The Local Gallery works offline, and nothing is uploaded or backed up until you explicitly set up backup.",
                primaryLabel = "Allow access",
                primaryAction = onRequestPermission,
                secondaryLabel = "Open Android settings",
                secondaryAction = onOpenSettings,
                tertiaryLabel = "Refresh",
                tertiaryAction = onRefresh,
            )
        }
        GalleryPlaceholder.PartialEmpty -> PanelCopy(
            icon = FcgIcons.Image,
            title = "No items in your selected access",
            body = "You allowed access to selected photos and videos only. Choose more in Android's permission settings to show them here. Items you didn't select are not marked as missing.",
            primaryLabel = "Manage selection",
            primaryAction = onRequestPermission,
            secondaryLabel = "Open Android settings",
            secondaryAction = onOpenSettings,
            tertiaryLabel = "Refresh",
            tertiaryAction = onRefresh,
        )
        GalleryPlaceholder.EmptyFull -> PanelCopy(
            icon = FcgIcons.PhotoLibrary,
            title = "No photos or videos found",
            body = "Photos and videos shown in Android's gallery will appear here. Nothing on this device has been indexed yet.",
            primaryLabel = "Refresh",
            primaryAction = onRefresh,
            secondaryLabel = null,
            secondaryAction = null,
        )
        GalleryPlaceholder.FilteredEmpty -> PanelCopy(
            icon = FcgIcons.FilterList,
            title = "No items match these filters",
            body = "Try a different search, folder, category or date filter.",
            primaryLabel = "Clear filters",
            primaryAction = onClearFilters,
            secondaryLabel = null,
            secondaryAction = null,
        )
        GalleryPlaceholder.HiddenEmpty -> PanelCopy(
            icon = FcgIcons.VisibilityOff,
            title = "No hidden items",
            body = "Items you hide are listed here. Hiding does not delete local files or any Telegram backup.",
            primaryLabel = "Back to gallery",
            primaryAction = onExitHiddenMode,
            secondaryLabel = null,
            secondaryAction = null,
        )
        is GalleryPlaceholder.ScanFailed -> PanelCopy(
            icon = FcgIcons.Warning,
            title = "Local media couldn't be read",
            body = "${placeholder.failures} item(s) could not be read. Your library may be incomplete. Try refreshing.",
            primaryLabel = "Refresh",
            primaryAction = onRefresh,
            secondaryLabel = null,
            secondaryAction = null,
        )
    }

    if (copy != null) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 480.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = FcgDimens.lg, vertical = FcgDimens.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
            ) {
                if (placeholder == GalleryPlaceholder.Loading) {
                    CircularProgressIndicator(modifier = Modifier.size(36.dp), strokeWidth = 3.dp)
                } else {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .background(colors.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = copy.icon,
                            contentDescription = null,
                            tint = colors.onPrimaryContainer,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
                Text(
                    text = copy.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = copy.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceMuted,
                    textAlign = TextAlign.Center,
                )
                if (copy.primaryLabel != null && copy.primaryAction != null) {
                    Spacer(Modifier.height(FcgDimens.xxs))
                    Button(
                        onClick = copy.primaryAction,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(copy.primaryLabel) }
                }
                if (copy.secondaryLabel != null && copy.secondaryAction != null) {
                    TextButton(
                        onClick = copy.secondaryAction,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(copy.secondaryLabel) }
                }
                if (copy.tertiaryLabel != null && copy.tertiaryAction != null) {
                    TextButton(
                        onClick = copy.tertiaryAction,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(copy.tertiaryLabel) }
                }
            }
        }
    }
}

@Composable
fun MetadataRow(label: String, value: String) {
    val colors = FcgTheme.colors
    Column(Modifier.fillMaxWidth().padding(vertical = FcgDimens.xs)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceMuted,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurface,
        )
    }
    HorizontalDivider(color = colors.outline.copy(alpha = 0.4f))
}
