package com.fcg.app.ui.components

import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapAndDrag
import androidx.compose.foundation.gestures.pointerInput
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitPointerEvent
import androidx.compose.foundation.gestures.awaitPointerEventScope
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ComposedModifier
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.window.LayoutCoordinates
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import com.fcg.app.platform.PermissionUiStatus
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgMotion
import com.fcg.app.ui.designsystem.FcgShape
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.app.ui.local.GalleryFormatting
import com.fcg.app.ui.local.RelationCopy
import com.fcg.core.model.LocalBackupRelation
import com.fcg.core.model.LocalFolderSummary
import com.fcg.core.model.LocalMediaSort
import com.fcg.core.model.MediaCategory

/**
 * Lumen Component Library (§8)
 * Replaces legacy per-screen components with reusable, design-system compliant components.
 */

// ============================================================================
// ICON + TEXT BADGE
// ============================================================================

@Composable
fun relationColors(relation: LocalBackupRelation): Pair<Color, Color> {
    val colors = FcgTheme.colors
    return when (relation) {
        LocalBackupRelation.NOT_BACKED_UP -> colors.surfaceContainer to colors.onSurfaceVariant
        LocalBackupRelation.BACKED_UP -> colors.successContainer to colors.success
        LocalBackupRelation.LOCAL_CHANGED -> colors.warningContainer to colors.warning
        LocalBackupRelation.REMOTE_UNAVAILABLE -> colors.errorContainer to colors.error
    }
}

@Composable
fun relationIcon(relation: LocalBackupRelation): ImageVector {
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
        shape = FcgShape.xs,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (compact) FcgDimens.xxs else FcgDimens.xs, vertical = FcgDimens.xxxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xxxs),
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

/**
 * Status pill for backup states in lists/tiles — compact form of RelationBadge
 * with optional filled/outlined variants per D-05.
 */
@Composable
fun FcgStatusPill(
    relation: LocalBackupRelation,
    filled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val (container, content) = relationColors(relation)
    val label = RelationCopy.shortLabel(relation)
    Surface(
        modifier = modifier,
        color = if (filled) container else Color.Transparent,
        contentColor = content,
        shape = FcgShape.pill,
        border = if (!filled) BorderStroke(1.dp, content) else null,
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = FcgDimens.xs, vertical = FcgDimens.xxxs)
                .semantics { contentDescription = label },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xxxs),
        ) {
            Icon(
                imageVector = relationIcon(relation),
                contentDescription = null,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ============================================================================
// INFO BANNER
// ============================================================================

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
        shape = FcgShape.sm,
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
                            modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                        ) { Text(secondaryActionLabel) }
                    }
                    if (actionLabel != null && onAction != null) {
                        TextButton(
                            onClick = onAction,
                            modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                        ) { Text(actionLabel) }
                    }
                }
            }
        }
    }
}

// ============================================================================
// TOP BAR (collapsing large title, search, actions)
// ============================================================================

@Composable
fun FcgTopBar(
    title: String,
    subtitle: String? = null,
    backAction: (() -> Unit)? = null,
    searchAction: (() -> Unit)? = null,
    filterAction: (() -> Unit)? = null,
    moreActions: (() -> Unit)? = null,
    menuItems: List<DropdownMenuItemData> = emptyList(),
    showSearchField: Boolean = false,
    searchText: String = "",
    onSearchChange: (String) -> Unit = {},
    onSearchClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val motion = FcgTheme.motion

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .heightIn(min = 56.dp)
            .animateContentSize(motion.spatialDefault),
        color = colors.surface,
        contentColor = colors.onSurface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = FcgDimens.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (backAction != null) {
                IconButton(
                    onClick = backAction,
                    modifier = Modifier.size(FcgDimens.touchTarget),
                ) {
                    Icon(FcgIcons.ArrowBack, contentDescription = "Back")
                }
            } else {
                Spacer(Modifier.size(FcgDimens.touchTarget))
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = FcgDimens.sm),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                subtitle?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (showSearchField) {
                OutlinedTextField(
                    value = searchText,
                    onValueChange = onSearchChange,
                    modifier = Modifier
                        .widthIn(min = 160.dp, max = 280.dp)
                        .heightIn(min = 36.dp),
                    singleLine = true,
                    placeholder = { Text("Search…") },
                    leadingIcon = { Icon(FcgIcons.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchText.isNotEmpty()) {
                            IconButton(
                                onClick = onSearchClose ?: { onSearchChange("") },
                                modifier = Modifier.size(FcgDimens.touchTarget),
                            ) {
                                Icon(FcgIcons.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    colors = androidx.compose.material3.TextFieldDefaults.outlinedTextFieldColors(
                        containerColor = colors.surfaceContainerLow,
                        focusedContainerColor = colors.surfaceContainerLow,
                    ),
                )
            } else {
                if (searchAction != null) {
                    IconButton(
                        onClick = searchAction,
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(FcgIcons.Search, contentDescription = "Search")
                    }
                }
                if (filterAction != null) {
                    IconButton(
                        onClick = filterAction,
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(FcgIcons.FilterList, contentDescription = "Filter and sort")
                    }
                }
            }

            if (moreActions != null || menuItems.isNotEmpty()) {
                var menuOpen by remember { mutableStateOf(false) }
                Box {
                    IconButton(
                        onClick = { moreActions?.invoke(); menuOpen = !menuOpen },
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(FcgIcons.MoreVert, contentDescription = "More options")
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        containerColor = colors.surface,
                    ) {
                        menuItems.forEach { item ->
                            DropdownMenuItem(
                                text = { Text(item.label) },
                                leadingIcon = item.leadingIcon?.let { { Icon(it, contentDescription = null) } },
                                onClick = {
                                    item.onClick?.invoke()
                                    menuOpen = false
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

data class DropdownMenuItemData(
    val label: String,
    val onClick: () -> Unit,
    val leadingIcon: ImageVector? = null,
)

// ============================================================================
// NAV BAR (floating pill, hide-on-scroll, predictive back)
// ============================================================================

@Composable
fun FcgNavBar(
    tabs: List<NavTab>,
    currentTab: NavTab,
    onTabSelect: (NavTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val motion = FcgTheme.motion

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = FcgDimens.md, vertical = FcgDimens.xs)
            .animateContentSize(motion.spatialFast),
        color = colors.surfaceContainerHigh,
        shape = FcgShape.xxl,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = FcgDimens.xs, vertical = FcgDimens.xxxs),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                NavTabItem(
                    tab = tab,
                    selected = tab == currentTab,
                    onClick = { onTabSelect(tab) },
                )
            }
        }
    }
}

@Composable
private fun NavTabItem(
    tab: NavTab,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = FcgTheme.colors
    val container = if (selected) colors.primaryContainer else Color.Transparent
    val content = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant

    Column(
        modifier = Modifier
            .widthIn(min = 56.dp)
            .heightIn(min = 48.dp)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = FcgDimens.sm, vertical = FcgDimens.xxs)
            .background(container, FcgShape.pill),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = if (selected) tab.filledIcon else tab.outlinedIcon,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(FcgDimens.iconSize),
        )
        Text(
            text = tab.label,
            style = MaterialTheme.typography.labelSmall,
            color = content,
        )
    }
}

data class NavTab(
    val label: String,
    val outlinedIcon: ImageVector,
    val filledIcon: ImageVector,
)

// ============================================================================
// NAV RAIL (≥600dp)
// ============================================================================

@Composable
fun FcgNavRail(
    tabs: List<NavTab>,
    currentTab: NavTab,
    onTabSelect: (NavTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors

    Surface(
        modifier = modifier
            .fillMaxHeight()
            .width(80.dp)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = FcgDimens.xs),
        color = colors.surface,
        contentColor = colors.onSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        ) {
            tabs.forEach { tab ->
                NavRailItem(
                    tab = tab,
                    selected = tab == currentTab,
                    onClick = { onTabSelect(tab) },
                )
            }
        }
    }
}

@Composable
private fun NavRailItem(
    tab: NavTab,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = FcgTheme.colors
    val container = if (selected) colors.primaryContainer else Color.Transparent
    val content = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant

    Column(
        modifier = Modifier
            .size(width = 80.dp, height = 64.dp)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .background(container, FcgShape.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = if (selected) tab.filledIcon else tab.outlinedIcon,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(FcgDimens.iconSize),
        )
        Text(
            text = tab.label,
            style = MaterialTheme.typography.labelSmall,
            color = content,
        )
    }
}

// ============================================================================
// SEARCH FIELD (icon action in Photos top bar)
// ============================================================================

@Composable
fun FcgSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
        singleLine = true,
        placeholder = { Text("Search filenames and types") },
        leadingIcon = { Icon(FcgIcons.Search, contentDescription = null) },
        trailingIcon = {
            if (value.isNotEmpty()) {
                IconButton(
                    onClick = onClose ?: { onValueChange("") },
                    modifier = Modifier.size(FcgDimens.touchTarget),
                ) {
                    Icon(FcgIcons.Close, contentDescription = "Clear search")
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        colors = androidx.compose.material3.TextFieldDefaults.outlinedTextFieldColors(
            containerColor = colors.surfaceContainerLow,
            focusedContainerColor = colors.surfaceContainerLow,
        ),
    )
}

// ============================================================================
// CHIP ROW (single row for category/date/sort filters)
// ============================================================================

@Composable
fun FcgChipRow(
    chips: List<FcgChip>,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = FcgDimens.screenPaddingCompact),
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { chip ->
            FilterChip(
                selected = chip.selected,
                onClick = chip.onClick,
                label = { Text(chip.label) },
                leadingIcon = chip.leadingIcon?.let { { Icon(it, contentDescription = null) } },
                trailingIcon = chip.trailingIcon?.let { { Icon(it, contentDescription = "Remove filter") } },
            )
        }
    }
}

data class FcgChip(
    val label: String,
    val selected: Boolean,
    val onClick: () -> Unit,
    val leadingIcon: ImageVector? = null,
    val trailingIcon: ImageVector? = null,
)

// ============================================================================
// MEDIA TILE (edge-to-edge, sticky badges, video overlay, selection ring)
// ============================================================================

@Composable
fun FcgMediaTile(
    entry: com.fcg.app.ui.local.LocalMediaEntryUi,
    selectionMode: Boolean,
    selected: Boolean,
    permissionDenied: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    showBackupStatus: Boolean = true,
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
        if (showBackupStatus) {
            append(", Backup status: ")
            append(RelationCopy.label(entry.relation))
        }
        if (selectionMode) {
            append(if (selected) ", Selected" else ", Not selected")
        }
    }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(FcgShape.tileDense)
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
                    .padding(FcgDimens.xxxs),
                color = Color.Black.copy(alpha = 0.68f),
                contentColor = Color.White,
                shape = FcgShape.xs,
            ) {
                Text(
                    text = GalleryFormatting.duration(item.durationMs),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
                    modifier = Modifier.padding(horizontal = FcgDimens.xxxs, vertical = FcgDimens.xxxxs),
                )
            }
        }

        if (showBackupStatus) {
            RelationBadge(
                relation = entry.relation,
                compact = true,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(FcgDimens.xxxs),
            )
        }

        if (selectionMode && usable) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(FcgDimens.xxxs)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(if (selected) colors.primary else colors.surface.copy(alpha = 0.9f))
                    .border(1.5.dp, if (selected) colors.primary else colors.onSurfaceVariant, CircleShape),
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
        modifier = Modifier.fillMaxSize().padding(FcgDimens.xs),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(FcgDimens.thumbnailIconSize),
        )
        if (label != null) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

// ============================================================================
// DAY HEADER (sticky serif month divider, count badge)
// ============================================================================

@Composable
fun FcgDayHeader(
    label: String,
    count: Int,
    isUnknownDate: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val serifStyle = MaterialTheme.typography.titleMedium.copy(
        fontFamily = com.fcg.app.ui.designsystem.FcgType.Serif,
        fontWeight = FontWeight.Normal,
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = FcgDimens.xs, bottom = FcgDimens.xxs)
            .semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
    ) {
        Text(
            text = label,
            style = serifStyle,
            color = colors.onSurface,
        )
        Text(
            text = if (count == 1) "1 item" else "$count items",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
        )
    }
}

// ============================================================================
// MONTH HEADER (for levels 5-6)
// ============================================================================

@Composable
fun FcgMonthHeader(
    label: String,
    count: Int,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val serifStyle = MaterialTheme.typography.headlineSmall.copy(
        fontFamily = com.fcg.app.ui.designsystem.FcgType.Serif,
        fontWeight = FontWeight.Normal,
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = FcgDimens.sm, bottom = FcgDimens.xs)
            .semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
    ) {
        Text(
            text = label,
            style = serifStyle,
            color = colors.onSurface,
        )
        Text(
            text = if (count == 1) "1 item" else "$count items",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
        )
    }
}

// ============================================================================
// SCRUBBER (A-Z + months, tap→jump, drag→scrub)
// ============================================================================

@Composable
fun FcgScrubber(
    scrubItems: List<ScrubItem>,
    currentIndex: Int,
    onItemClick: (Int) -> Unit,
    onDrag: (Float) -> Unit, // 0..1 normalized position
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors

    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(32.dp)
            .pointerInput(Unit) {
                detectTapAndDrag(
                    onTap = { pos ->
                        val index = (pos * scrubItems.size).coerceIn(0, scrubItems.size - 1)
                        onItemClick(index)
                    },
                    onDrag = { pos ->
                        onDrag(pos.coerceIn(0f, 1f))
                    },
                )
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = FcgDimens.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FcgDimens.xxxs),
        ) {
            scrubItems.forEachIndexed { index, item ->
                val isCurrent = index == currentIndex
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.sp,
                        lineHeight = 12.sp,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = if (isCurrent) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.6f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

data class ScrubItem(
    val label: String,
    val targetIndex: Int,
)

// ============================================================================
// SELECTION TOP BAR
// ============================================================================

@Composable
fun FcgSelectionTopBar(
    count: Int,
    onExit: () -> Unit,
    onOpenDetails: (() -> Unit)? = null,
    onSelectAll: (() -> Unit)? = null,
    allSelected: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .heightIn(min = 56.dp)
            .padding(horizontal = FcgDimens.xxs),
        color = colors.surface,
        contentColor = colors.onSurface,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onExit,
                modifier = Modifier.size(FcgDimens.touchTarget),
            ) {
                Icon(FcgIcons.Close, contentDescription = "Exit selection mode")
            }
            Text(
                text = "$count selected",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            if (count == 1) {
                onOpenDetails?.let { detailsAction ->
                    IconButton(
                        onClick = detailsAction,
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(FcgIcons.Info, contentDescription = "Selected item details")
                    }
                }
            }
            onSelectAll?.let { selectAllAction ->
                TextButton(
                    onClick = selectAllAction,
                    enabled = !allSelected,
                    modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                ) {
                    Text("Select all")
                }
            }
        }
    }
}

// ============================================================================
// SELECTION TOOLBAR (floating, 4 equal icons)
// ============================================================================

@Composable
fun FcgSelectionToolbar(
    count: Int,
    isHiddenMode: Boolean,
    onShare: () -> Unit,
    onHide: () -> Unit,
    onBackup: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val enabled = count > 0

    Surface(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = FcgDimens.md, vertical = FcgDimens.sm),
        color = colors.surfaceContainerHigh,
        shape = FcgShape.xl,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = FcgDimens.xs, vertical = FcgDimens.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            SelectionToolbarButton(
                icon = FcgIcons.Share,
                label = "Share",
                enabled = enabled,
                onClick = onShare,
            )
            SelectionToolbarButton(
                icon = if (isHiddenMode) FcgIcons.Visibility else FcgIcons.VisibilityOff,
                label = if (isHiddenMode) "Unhide" else "Hide",
                enabled = enabled,
                onClick = onHide,
            )
            SelectionToolbarButton(
                icon = FcgIcons.CloudUpload,
                label = "Back up",
                enabled = enabled,
                onClick = onBackup,
            )
            SelectionToolbarButton(
                icon = FcgIcons.Delete,
                label = "Delete local",
                enabled = enabled,
                destructive = true,
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun SelectionToolbarButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val colors = FcgTheme.colors
    val tint = when {
        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.45f)
        destructive -> colors.error
        else -> colors.onSurface
    }
    Column(
        modifier = Modifier
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .weight(1f),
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

// ============================================================================
// SHEET (rounded, elevation, drag handle, full-screen at compact)
// ============================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FcgSheet(
    sheetState: ModalBottomSheetState,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = FcgTheme.colors
    val motion = FcgTheme.motion

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = colors.surface,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = FcgDimens.sm),
        ) {
            // Drag handle
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(4.dp)
                        .background(colors.outlineVariant, FcgShape.pill),
                )
            }
            content()
        }
    }
}

// ============================================================================
// DIALOG (rounded, semantic roles, consistent button order)
// ============================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FcgDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = FcgTheme.colors

    AlertDialog(
        onDismissRequest = onDismissRequest,
        containerColor = colors.surface,
        modifier = modifier,
        title = { Text("") },
        text = { content() },
        confirmButton = { confirmButton() },
        dismissButton = { dismissButton() },
    )
}

// ============================================================================
// EMPTY STATE (icon, headline, body, primary + secondary actions)
// ============================================================================

@Composable
fun FcgEmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    primaryLabel: String? = null,
    primaryAction: (() -> Unit)? = null,
    secondaryLabel: String? = null,
    secondaryAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .padding(horizontal = FcgDimens.lg, vertical = FcgDimens.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(colors.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(32.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = colors.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (primaryLabel != null && primaryAction != null) {
                Spacer(Modifier.height(FcgDimens.xxs))
                Button(
                    onClick = primaryAction,
                    modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                ) { Text(primaryLabel) }
            }
            if (secondaryLabel != null && secondaryAction != null) {
                TextButton(
                    onClick = secondaryAction,
                    modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                ) { Text(secondaryLabel) }
            }
        }
    }
}

// ============================================================================
// SKELETON GRID (placeholder tiles while paging)
// ============================================================================

@Composable
fun FcgSkeletonGrid(
    columns: Int,
    rows: Int = 4,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(0.dp),
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.tileGap),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.tileGap),
    ) {
        items(count = columns * rows, key = { i -> "skeleton:$i" }) { index ->
            val isOdd = index % 2 == 0
            Box(
                modifier = Modifier
                    .aspectRatio(1f)
                    .clip(FcgShape.tileDense)
                    .background(
                        if (isOdd) colors.surfaceContainer else colors.surfaceContainerLow
                    ),
            ) {
                if (isOdd) {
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

// ============================================================================
// PROGRESS (Linear + Circular, themed)
// ============================================================================

@Composable
fun FcgProgress(
    modifier: Modifier = Modifier,
    indeterminate: Boolean = true,
    progress: Float = 0f,
) {
    val colors = FcgTheme.colors
    LinearProgressIndicator(
        modifier = modifier,
        color = colors.primary,
        trackColor = colors.surfaceContainer,
        progress = if (indeterminate) null else progress,
    )
}

// ============================================================================
// SETTING GROUP + ROW (grouped sections with dividers)
// ============================================================================

@Composable
fun FcgSettingGroup(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = FcgTheme.colors

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = FcgDimens.screenPaddingCompact, vertical = FcgDimens.sm),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.xs),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.1.sp,
            ),
            color = colors.onSurfaceVariant,
        )
        content()
    }
}

@Composable
fun FcgSettingRow(
    label: String,
    description: String? = null,
    trailing: @Composable () -> Unit,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val baseModifier = modifier
        .fillMaxWidth()
        .heightIn(min = FcgDimens.touchTarget)
        .padding(horizontal = FcgDimens.md, vertical = FcgDimens.xs)

    val clickableModifier = if (onClick != null) {
        baseModifier
            .clickable(onClick = onClick)
            .semantics { contentDescription = label }
    } else {
        baseModifier
    }

    Row(
        modifier = clickableModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.sm),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
            )
            description?.let { desc ->
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        trailing()
    }
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = FcgDimens.md),
        color = colors.outlineVariant.copy(alpha = 0.4f),
    )
}

// ============================================================================
// SEGMENTED CONTROL (pill background, selected segment filled)
// ============================================================================

@Composable
fun FcgSegmented<T>(
    options: List<SegmentedOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors

    Row(
        modifier = modifier
            .background(colors.surfaceContainer, FcgShape.pill)
            .padding(FcgDimens.xxxs),
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xxxs),
    ) {
        options.forEach { option ->
            val isSelected = option.value == selected
            Box(
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .clickable(onClick = { onSelect(option.value) })
                    .semantics {
                        this.selected = isSelected
                        stateDescription = if (isSelected) "Selected" else "Not selected"
                    }
                    .background(if (isSelected) colors.primaryContainer else Color.Transparent, FcgShape.pill)
                    .padding(horizontal = FcgDimens.md, vertical = FcgDimens.xs),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                )
            }
        }
    }
}

data class SegmentedOption<T>(
    val value: T,
    val label: String,
)

// ============================================================================
// SWITCH (themed)
// ============================================================================

@Composable
fun FcgSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    androidx.compose.material3.Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        colors = androidx.compose.material3.SwitchDefaults.colors(
            checkedThumbColor = colors.primary,
            checkedTrackColor = colors.primaryContainer,
            uncheckedThumbColor = colors.onSurfaceVariant,
            uncheckedTrackColor = colors.surfaceContainerHigh,
        ),
    )
}

// ============================================================================
// BANNER (in-line informational, dismissible)
// ============================================================================

@Composable
fun FcgBanner(
    icon: ImageVector,
    text: String,
    onDismiss: (() -> Unit)? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    InfoBanner(
        icon = icon,
        text = text,
        containerColor = FcgTheme.colors.primaryContainer,
        contentColor = FcgTheme.colors.onPrimaryContainer,
        modifier = modifier,
        actionLabel = actionLabel,
        onAction = onAction,
        secondaryActionLabel = onDismiss?.let { "Dismiss" },
        onSecondaryAction = onDismiss,
    )
}

// ============================================================================
// FILMSTRIP (horizontal pager for viewer thumbnails)
// ============================================================================

@Composable
fun FcgFilmstrip(
    entries: List<com.fcg.app.ui.local.LocalMediaEntryUi>,
    currentIndex: Int,
    onItemClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val pagerState = remember { androidx.compose.foundation.pager.PagerState(currentPage = currentIndex) }

    androidx.compose.foundation.pager.HorizontalPager(
        state = pagerState,
        modifier = modifier
            .height(80.dp)
            .fillMaxWidth(),
        itemCount = entries.size,
    ) { index ->
        val entry = entries[index]
        val isCurrent = index == currentIndex
        Box(
            modifier = Modifier
                .width(60.dp)
                .padding(horizontal = FcgDimens.xs)
                .clickable(onClick = { onItemClick(index) })
                .semantics {
                    this.selected = isCurrent
                    contentDescription = "Thumbnail ${index + 1} of ${entries.size}"
                }
                .border(if (isCurrent) 2.dp else 0.dp, colors.primary, FcgShape.xs),
            contentAlignment = Alignment.Center,
        ) {
            val uri = entry.item.contentUri
            if (uri != null && uri.isNotBlank()) {
                val context = LocalContext.current
                val request = remember(uri) {
                    ImageRequest.Builder(context).data(uri).build()
                }
                SubcomposeAsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(FcgShape.xs),
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(FcgShape.xs)
                        .background(colors.surfaceContainer),
                ) {
                    Icon(
                        imageVector = FcgIcons.Image,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center).size(24.dp),
                    )
                }
            }
        }
    }
}