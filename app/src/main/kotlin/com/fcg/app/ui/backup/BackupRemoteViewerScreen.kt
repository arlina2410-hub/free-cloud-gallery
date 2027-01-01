package com.fcg.app.ui.backup

import android.net.Uri
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.data.CacheEntryState
import com.fcg.core.model.MediaCategory

/**
 * Remote-only viewer for confirmed backups. Nothing is downloaded until the user explicitly taps
 * "Download original for viewing"; only the bounded app-private cache is used and cleared/evicted
 * content never affects the remote copy or restored files. No streaming/partial playback is used.
 */
@Composable
fun BackupRemoteViewerScreen(
    viewer: RemoteViewerState,
    cacheState: CacheEntryState?,
    callbacks: BackupCallbacks,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val record = viewer.record
    val category = BackupGalleryQuerying.categoryFor(record)

    BackHandler { callbacks.onCloseRemoteViewer() }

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
                    horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                ) {
                    IconButton(
                        onClick = callbacks.onCloseRemoteViewer,
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(FcgIcons.Close, contentDescription = "Close remote viewer")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = record.originalDisplayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                            maxLines = 1,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = "Confirmed remote backup · ${BackupFormatting.categoryLabel(category)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceMuted,
                        )
                    }
                    if (cacheState is CacheEntryState.Cached) {
                        IconButton(
                            onClick = { callbacks.onEvictCachedBackup(record.id) },
                            modifier = Modifier.size(FcgDimens.touchTarget),
                        ) {
                            Icon(FcgIcons.Delete, contentDescription = "Remove from app cache")
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = FcgDimens.screenPaddingCompact, vertical = FcgDimens.sm),
                verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
            ) {
                BackupCard(containerColor = colors.surfaceContainer) {
                    BackupMetaLine("Original size: ${BackupFormatting.formatBytes(record.originalSizeBytes)}")
                    BackupMetaLine("MIME type: ${record.originalMimeType ?: "Unknown"}")
                    BackupMetaLine("Uploaded: ${BackupFormatting.formatDateTime(record.uploadedAtMillis)}")
                    BackupMetaLine("Integrity: ${BackupFormatting.integrityLabel(record.integrity.level)}")
                }

                when (cacheState) {
                    is CacheEntryState.Cached -> {
                        BackupSuccessBanner(
                            "Cached locally in FCG's app-private cache · ${BackupFormatting.formatBytes(cacheState.sizeBytes)} · verified before display. This is not a restored file.",
                        )
                        when (category) {
                            MediaCategory.PHOTO -> RemotePhotoContent(
                                file = cacheState.file,
                                description = "${record.originalDisplayName}, cached remote original",
                            )
                            MediaCategory.VIDEO -> RemoteVideoContent(
                                file = cacheState.file,
                                description = "${record.originalDisplayName}, cached remote original",
                            )
                            MediaCategory.FILE -> {
                                BackupBanner(
                                    text = "This original is a general file. FCG cached it after your explicit request and can show its metadata here. Opening arbitrary file types is outside this viewer.",
                                    icon = FcgIcons.Description,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
                            OutlinedButton(
                                onClick = { callbacks.onEvictCachedBackup(record.id) },
                                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                            ) { Text("Remove from app cache") }
                        }
                    }

                    is CacheEntryState.Downloading -> {
                        BackupBanner(
                            text = "Downloading the original into FCG's app-private cache. Only gateway-reported bytes are shown; this is not a restored file and the download is verified before display.",
                            icon = FcgIcons.Info,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(
                                text = buildString {
                                    append("Reported bytes: ${BackupFormatting.formatBytes(cacheState.bytesDownloaded)}")
                                    cacheState.totalBytes?.let { append(" of ${BackupFormatting.formatBytes(it)}") }
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurface,
                            )
                        }
                        OutlinedButton(
                            onClick = callbacks.onCancelRemoteFetch,
                            modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                        ) { Text("Cancel download") }
                    }

                    is CacheEntryState.Failed -> {
                        BackupErrorBanner(
                            "Download failed: ${cacheState.category.userMessage}" +
                                (cacheState.detail?.let { " — $it" } ?: ""),
                        )
                        Button(
                            onClick = callbacks.onRequestRemoteFetch,
                            modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                        ) { Text("Retry download") }
                    }

                    CacheEntryState.Cancelled -> {
                        BackupBanner(
                            text = "The download was cancelled and no partial file was kept. The remote backup is unchanged.",
                            icon = FcgIcons.Warning,
                            containerColor = colors.warningContainer,
                            contentColor = colors.onSemanticContainer,
                        )
                        ShowFetchPrompt(callbacks)
                    }

                    null, CacheEntryState.NotCached -> ShowFetchPrompt(callbacks)
                }

                if (cacheState !is CacheEntryState.Cached && cacheState !is CacheEntryState.Downloading) {
                    BackupBanner(
                        text = "No remote thumbnail or stream is loaded automatically. The Backup Gallery remains metadata-only until you request an on-demand fetch into the bounded app-private cache.",
                        icon = FcgIcons.Lock,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShowFetchPrompt(callbacks: BackupCallbacks) {
    val colors = FcgTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
        Button(
            onClick = callbacks.onRequestRemoteFetch,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = FcgDimens.touchTarget),
        ) { Text("Download original for viewing") }
        Text(
            text = "Downloads the original into FCG's app-private cache and verifies size and SHA-256 against the confirmed record when available. You can cancel the download or remove cached content at any time; neither action touches the remote backup or your restored files.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )
    }
}

@Composable
private fun RemotePhotoContent(
    file: java.io.File,
    description: String,
) {
    val context = LocalContext.current
    val request = remember(file) {
        ImageRequest.Builder(context).data(file).build()
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 240.dp, max = 520.dp)
            .background(FcgTheme.colors.surfaceContainer),
        contentAlignment = Alignment.Center,
    ) {
        SubcomposeAsyncImage(
            model = request,
            contentDescription = description,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 520.dp),
            loading = {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
            },
            error = {
                Text(
                    text = "This device cannot decode the cached image.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FcgTheme.colors.error,
                    modifier = Modifier.padding(FcgDimens.md),
                )
            },
        )
    }
}

@Composable
private fun RemoteVideoContent(
    file: java.io.File,
    description: String,
) {
    val context = LocalContext.current
    var playing by remember(file) { mutableStateOf(false) }
    var errorText by remember(file) { mutableStateOf<String?>(null) }
    val player = remember(file) {
        ExoPlayer.Builder(context.applicationContext).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            playWhenReady = false
            prepare()
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    playing = false
                    player.seekTo(0L)
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                errorText = "This device cannot play the cached video (${error.errorCodeName})."
                playing = false
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.xs),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 220.dp, max = 420.dp)
                .background(androidx.compose.ui.graphics.Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).also { view ->
                        player.setVideoSurfaceView(view)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 220.dp, max = 420.dp)
                    .semantics { contentDescription = description },
            )
        }
        errorText?.let { BackupErrorBanner(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
            Button(
                onClick = {
                    if (playing) {
                        player.pause()
                    } else {
                        errorText = null
                        player.play()
                    }
                },
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) {
                Icon(
                    imageVector = if (playing) FcgIcons.PauseFill else FcgIcons.PlayArrowFill,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (playing) "Pause" else "Play",
                    modifier = Modifier.padding(start = FcgDimens.xs),
                )
            }
            TextButton(
                onClick = {
                    player.pause()
                    player.seekTo(0L)
                    playing = false
                },
                modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
            ) { Text("Restart") }
        }
        Text(
            text = "Playback uses the cached app-private copy through Media3. Streaming from Telegram is not used, and the restored/local copies are separate.",
            style = MaterialTheme.typography.bodySmall,
            color = FcgTheme.colors.onSurfaceMuted,
        )
    }
}
