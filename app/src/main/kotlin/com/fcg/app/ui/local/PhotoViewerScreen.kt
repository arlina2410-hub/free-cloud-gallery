package com.fcg.app.ui.local

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalMediaId
import kotlinx.coroutines.launch

/** Pure zoom/pan math kept separate so bounds are unit-testable without Android. */
object PhotoZoomMath {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 5f
    const val DOUBLE_TAP_SCALE = 2.5f
    const val BUTTON_STEP = 0.5f

    fun clampScale(scale: Float): Float = scale.coerceIn(MIN_SCALE, MAX_SCALE)

    fun clampOffset(offset: Offset, scale: Float, width: Float, height: Float): Offset {
        if (scale <= MIN_SCALE || width <= 0f || height <= 0f) return Offset.Zero
        val maxX = (width * (scale - 1f)) / 2f
        val maxY = (height * (scale - 1f)) / 2f
        return Offset(
            x = offset.x.coerceIn(-maxX, maxX),
            y = offset.y.coerceIn(-maxY, maxY),
        )
    }

    fun transform(
        currentScale: Float,
        currentOffset: Offset,
        width: Float,
        height: Float,
        centroid: Offset,
        pan: Offset,
        zoom: Float,
    ): Pair<Float, Offset> {
        val newScale = clampScale(currentScale * zoom)
        val factor = newScale / currentScale
        val relative = Offset(centroid.x - width / 2f, centroid.y - height / 2f)
        val raw = Offset(
            x = pan.x + factor * currentOffset.x + (1f - factor) * relative.x,
            y = pan.y + factor * currentOffset.y + (1f - factor) * relative.y,
        )
        return newScale to clampOffset(raw, newScale, width, height)
    }

    fun doubleTap(
        currentScale: Float,
        width: Float,
        height: Float,
        tap: Offset,
    ): Pair<Float, Offset> {
        if (currentScale > MIN_SCALE) return MIN_SCALE to Offset.Zero
        val target = DOUBLE_TAP_SCALE
        val relative = Offset(tap.x - width / 2f, tap.y - height / 2f)
        val raw = Offset((1f - target) * relative.x, (1f - target) * relative.y)
        return target to clampOffset(raw, target, width, height)
    }
}

class PhotoZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    var containerSize by mutableStateOf(IntSize.Zero)

    val isZoomed: Boolean get() = scale > PhotoZoomMath.MIN_SCALE + 0.001f
    val canZoomIn: Boolean get() = scale < PhotoZoomMath.MAX_SCALE - 0.001f
    val canZoomOut: Boolean get() = scale > PhotoZoomMath.MIN_SCALE + 0.001f

    fun reset() {
        scale = PhotoZoomMath.MIN_SCALE
        offset = Offset.Zero
    }

    fun zoomIn() {
        val target = PhotoZoomMath.clampScale(scale + PhotoZoomMath.BUTTON_STEP)
        scale = target
        offset = PhotoZoomMath.clampOffset(offset, target, containerSize.width.toFloat(), containerSize.height.toFloat())
    }

    fun zoomOut() {
        val target = PhotoZoomMath.clampScale(scale - PhotoZoomMath.BUTTON_STEP)
        scale = target
        offset = PhotoZoomMath.clampOffset(offset, target, containerSize.width.toFloat(), containerSize.height.toFloat())
    }

    fun transform(centroid: Offset, pan: Offset, zoom: Float, size: IntSize) {
        val (newScale, newOffset) = PhotoZoomMath.transform(
            currentScale = scale,
            currentOffset = offset,
            width = size.width.toFloat(),
            height = size.height.toFloat(),
            centroid = centroid,
            pan = pan,
            zoom = zoom,
        )
        scale = newScale
        offset = newOffset
    }

    fun doubleTap(size: IntSize, tap: Offset) {
        val (newScale, newOffset) = PhotoZoomMath.doubleTap(
            currentScale = scale,
            width = size.width.toFloat(),
            height = size.height.toFloat(),
            tap = tap,
        )
        scale = newScale
        offset = newOffset
    }
}

@Composable
fun PhotoViewerScreen(
    viewer: ViewerState,
    permissionDenied: Boolean,
    callbacks: GalleryCallbacks,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val motion = FcgTheme.motion
    val entries = viewer.entries
    if (entries.isEmpty()) return
    val initialIndex = entries.indexOfFirst { it.item.id == viewer.currentId }.coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = initialIndex, pageCount = { entries.size })
    val scope = rememberCoroutineScope()
    val zoomStates = remember { HashMap<LocalMediaId, PhotoZoomState>() }
    fun zoomStateFor(id: LocalMediaId): PhotoZoomState = zoomStates.getOrPut(id) { PhotoZoomState() }
    val currentEntry = viewer.current ?: entries.getOrNull(initialIndex) ?: return
    val currentZoom = zoomStateFor(currentEntry.item.id)
    val currentUsable = currentEntry.isAccessible && !permissionDenied
    var currentPageZoomed by remember { mutableStateOf(false) }

    BackHandler { callbacks.onCloseViewer() }

    LaunchedEffect(viewer.currentId) {
        val index = entries.indexOfFirst { it.item.id == viewer.currentId }
        if (index >= 0 && pagerState.currentPage != index) {
            pagerState.scrollToPage(index)
        }
    }
    LaunchedEffect(pagerState.currentPage, entries) {
        entries.getOrNull(pagerState.currentPage)?.let { entry ->
            if (entry.item.id != viewer.currentId) callbacks.onViewerPageChanged(entry.item.id)
        }
    }
    LaunchedEffect(currentZoom.scale, currentEntry.item.id) {
        currentPageZoomed = currentZoom.isZoomed
    }

    fun goToPage(index: Int) {
        if (index !in entries.indices) return
        scope.launch {
            if (motion.enabled) {
                pagerState.animateScrollToPage(index)
            } else {
                pagerState.scrollToPage(index)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Surface(color = colors.surface, contentColor = colors.onSurface) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(horizontal = FcgDimens.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = callbacks.onCloseViewer,
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(FcgIcons.ArrowBack, contentDescription = "Back to gallery")
                    }
                    Column(modifier = Modifier.weight(1f).padding(horizontal = FcgDimens.xxs)) {
                        Text(
                            text = "${viewer.currentIndex + 1} of ${entries.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceMuted,
                            modifier = Modifier.semantics {
                                stateDescription = "Photo ${viewer.currentIndex + 1} of ${entries.size}"
                            },
                        )
                        Text(
                            text = currentEntry.item.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = { callbacks.onOpenDetails(currentEntry.item.id) },
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(FcgIcons.Info, contentDescription = "Photo details")
                    }
                    val hidden = currentEntry.item.hidden
                    IconButton(
                        onClick = { callbacks.onSetItemHidden(currentEntry.item.id, !hidden) },
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(
                            imageVector = if (hidden) FcgIcons.Visibility else FcgIcons.VisibilityOff,
                            contentDescription = if (hidden) "Unhide photo" else "Hide photo",
                        )
                    }
                }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                userScrollEnabled = !currentPageZoomed,
            ) { page ->
                val entry = entries[page]
                ZoomablePhotoPage(
                    entry = entry,
                    pageIndex = page,
                    pageCount = entries.size,
                    permissionDenied = permissionDenied,
                    zoomState = zoomStateFor(entry.item.id),
                )
            }

            Surface(color = colors.surface, contentColor = colors.onSurface) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FcgDimens.xs, vertical = FcgDimens.xxs),
                    verticalArrangement = Arrangement.spacedBy(FcgDimens.xxs),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                    ) {
                        RelationBadge(relation = currentEntry.relation, compact = false)
                        Text(
                            text = GalleryFormatting.dateTime(GalleryDateGrouping.effectiveDate(currentEntry.item))
                                ?: "Date unknown",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        ViewerControlButton(
                            icon = FcgIcons.ChevronLeft,
                            description = "Previous photo",
                            enabled = viewer.currentIndex > 0,
                            onClick = { goToPage(viewer.currentIndex - 1) },
                        )
                        ViewerTextControlButton(
                            label = "−",
                            description = "Zoom out",
                            enabled = currentUsable && currentZoom.canZoomOut,
                            onClick = currentZoom::zoomOut,
                        )
                        ViewerTextControlButton(
                            label = "+",
                            description = "Zoom in",
                            enabled = currentUsable && currentZoom.canZoomIn,
                            onClick = currentZoom::zoomIn,
                        )
                        ViewerControlButton(
                            icon = FcgIcons.SettingsBackupRestore,
                            description = "Reset zoom",
                            enabled = currentUsable && currentZoom.isZoomed,
                            onClick = currentZoom::reset,
                        )
                        ViewerControlButton(
                            icon = FcgIcons.ChevronRight,
                            description = "Next photo",
                            enabled = viewer.currentIndex < entries.size - 1,
                            onClick = { goToPage(viewer.currentIndex + 1) },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                    ) {
                        OutlinedButton(
                            onClick = { callbacks.onShareItem(currentEntry.item.id) },
                            enabled = currentUsable,
                            modifier = Modifier.weight(1f).heightIn(min = FcgDimens.touchTarget),
                        ) {
                            Icon(FcgIcons.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(FcgDimens.xs))
                            Text("Share")
                        }
                        Button(
                            onClick = { callbacks.onRequestDeleteItem(currentEntry.item.id) },
                            enabled = !permissionDenied,
                            modifier = Modifier.weight(1f).heightIn(min = FcgDimens.touchTarget),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.errorContainer,
                                contentColor = colors.onErrorContainer,
                            ),
                        ) {
                            Icon(FcgIcons.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(FcgDimens.xs))
                            Text("Delete local")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomablePhotoPage(
    entry: LocalMediaEntryUi,
    pageIndex: Int,
    pageCount: Int,
    permissionDenied: Boolean,
    zoomState: PhotoZoomState,
) {
    val colors = FcgTheme.colors
    val item = entry.item
    val context = LocalContext.current
    var retryKey by remember(item.id) { mutableIntStateOf(0) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { zoomState.containerSize = it },
        contentAlignment = Alignment.Center,
    ) {
        when {
            permissionDenied -> ViewerStatusPlaceholder(
                icon = FcgIcons.Lock,
                title = "Media access is off",
                message = "Allow photo and video access to open this photo. Nothing is uploaded.",
            )
            item.accessState != LocalAccessState.ACCESSIBLE -> ViewerStatusPlaceholder(
                icon = FcgIcons.Image,
                title = "File is no longer accessible",
                message = "${GalleryFormatting.accessLabel(item.accessState)}. Return to the gallery and refresh to check again.",
            )
            item.contentUri.isNullOrBlank() -> ViewerStatusPlaceholder(
                icon = FcgIcons.Image,
                title = "Photo unavailable",
                message = "This item has no readable local location. The original file was not changed.",
            )
            else -> {
                val uri = item.contentUri
                val request = remember(uri, retryKey) {
                    ImageRequest.Builder(context).data(uri).build()
                }
                SubcomposeAsyncImage(
                    model = request,
                    contentDescription = "${item.displayName}. Photo ${pageIndex + 1} of $pageCount.",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(zoomState) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                do {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.size >= 2) {
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        val centroid = event.calculateCentroid(useCurrent = true)
                                        if (zoomChange != 1f || panChange != Offset.Zero) {
                                            zoomState.transform(centroid, panChange, zoomChange, size)
                                        }
                                        if (zoomState.isZoomed) {
                                            event.changes.forEach { change ->
                                                if (change.positionChanged()) change.consume()
                                            }
                                        }
                                    } else if (pressed.size == 1 && zoomState.isZoomed) {
                                        val change = pressed.first()
                                        val delta = change.positionChange()
                                        if (delta != Offset.Zero) {
                                            zoomState.transform(change.position, delta, 1f, size)
                                            change.consume()
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                        .pointerInput(zoomState) {
                            detectTapGestures(
                                onDoubleTap = { tap -> zoomState.doubleTap(size, tap) },
                            )
                        }
                        .graphicsLayer {
                            scaleX = zoomState.scale
                            scaleY = zoomState.scale
                            translationX = zoomState.offset.x
                            translationY = zoomState.offset.y
                        },
                    loading = {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(36.dp),
                                color = colors.primary,
                                strokeWidth = 3.dp,
                            )
                            Spacer(Modifier.size(FcgDimens.sm))
                            Text(
                                text = "Loading photo…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceMuted,
                            )
                        }
                    },
                    error = {
                        ViewerStatusPlaceholder(
                            icon = FcgIcons.Image,
                            title = "Photo couldn't be displayed",
                            message = "The file may be corrupt or use an unsupported format. The original file was not changed.",
                            actionLabel = "Retry",
                            onAction = { retryKey++ },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun ViewerStatusPlaceholder(
    icon: ImageVector,
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = FcgTheme.colors
    Column(
        modifier = Modifier.fillMaxSize().padding(FcgDimens.lg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.onSurfaceMuted,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.size(FcgDimens.sm))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.size(FcgDimens.xxs))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceMuted,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.size(FcgDimens.sm))
            Button(
                onClick = onAction,
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text(actionLabel) }
        }
    }
}

@Composable
private fun ViewerControlButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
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
private fun ViewerTextControlButton(
    label: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = FcgTheme.colors
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(FcgDimens.touchTarget)
            .semantics { contentDescription = description },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleLarge,
            color = if (enabled) colors.onSurface else colors.onSurfaceMuted.copy(alpha = 0.45f),
        )
    }
}
