package com.fcg.app.ui.local

import android.content.Context
import android.net.Uri
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalMediaItem
import kotlinx.coroutines.delay

enum class VideoPlaybackState { IDLE, BUFFERING, READY, ENDED }

interface VideoEngineListener {
    fun onPlaybackStateChanged(state: VideoPlaybackState)
    fun onIsPlayingChanged(isPlaying: Boolean)
    fun onPlayerError(errorCodeName: String)
}

/**
 * Small boundary around the approved Media3 ExoPlayer so lifecycle, state mapping and controls can
 * be tested without native codecs and so the player is always released with the screen.
 */
interface VideoEngine {
    fun addListener(listener: VideoEngineListener)
    fun removeListener(listener: VideoEngineListener)
    fun attachSurfaceView(view: SurfaceView)
    fun prepare()
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setMuted(muted: Boolean)
    fun currentPositionMs(): Long
    fun durationMs(): Long
    fun release()
}

typealias VideoEngineFactory = (Context, LocalMediaItem) -> VideoEngine

class ExoVideoEngine(
    context: Context,
    item: LocalMediaItem,
) : VideoEngine {
    private val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true,
        )
        .build()
    private var listener: VideoEngineListener? = null

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            listener?.onPlaybackStateChanged(
                when (playbackState) {
                    Player.STATE_BUFFERING -> VideoPlaybackState.BUFFERING
                    Player.STATE_READY -> VideoPlaybackState.READY
                    Player.STATE_ENDED -> VideoPlaybackState.ENDED
                    else -> VideoPlaybackState.IDLE
                },
            )
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            listener?.onIsPlayingChanged(isPlaying)
        }

        override fun onPlayerError(error: PlaybackException) {
            listener?.onPlayerError(error.errorCodeName)
        }
    }

    init {
        player.addListener(playerListener)
        val uri = item.contentUri?.takeIf { it.isNotBlank() }
        if (uri != null) {
            player.setMediaItem(MediaItem.fromUri(Uri.parse(uri)))
        }
        player.playWhenReady = false
    }

    override fun addListener(listener: VideoEngineListener) {
        this.listener = listener
    }

    override fun removeListener(listener: VideoEngineListener) {
        if (this.listener === listener) this.listener = null
    }

    override fun attachSurfaceView(view: SurfaceView) {
        player.setVideoSurfaceView(view)
    }

    override fun prepare() {
        player.prepare()
    }

    override fun play() {
        player.play()
    }

    override fun pause() {
        player.pause()
    }

    override fun seekTo(positionMs: Long) {
        player.seekTo(positionMs.coerceAtLeast(0L))
    }

    override fun setMuted(muted: Boolean) {
        player.volume = if (muted) 0f else 1f
    }

    override fun currentPositionMs(): Long = player.currentPosition.coerceAtLeast(0L)

    override fun durationMs(): Long = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L

    override fun release() {
        player.removeListener(playerListener)
        player.release()
    }
}

@Composable
fun VideoPlayerScreen(
    player: PlayerState,
    permissionDenied: Boolean,
    callbacks: GalleryCallbacks,
    modifier: Modifier = Modifier,
    engineFactory: VideoEngineFactory = { context, item -> ExoVideoEngine(context, item) },
) {
    val colors = FcgTheme.colors
    val entry = player.entry
    val item = entry.item
    val usable = item.accessState == LocalAccessState.ACCESSIBLE &&
        !permissionDenied &&
        !item.contentUri.isNullOrBlank()

    BackHandler { callbacks.onClosePlayer() }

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
                        onClick = callbacks.onClosePlayer,
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(FcgIcons.ArrowBack, contentDescription = "Back to gallery")
                    }
                    Column(modifier = Modifier.weight(1f).padding(horizontal = FcgDimens.xxs)) {
                        Text(
                            text = "Video",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceMuted,
                        )
                        Text(
                            text = item.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = { callbacks.onOpenDetails(item.id) },
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(FcgIcons.Info, contentDescription = "Video details")
                    }
                    val hidden = item.hidden
                    IconButton(
                        onClick = { callbacks.onSetItemHidden(item.id, !hidden) },
                        modifier = Modifier.size(FcgDimens.touchTarget),
                    ) {
                        Icon(
                            imageVector = if (hidden) FcgIcons.Visibility else FcgIcons.VisibilityOff,
                            contentDescription = if (hidden) "Unhide video" else "Hide video",
                        )
                    }
                }
            }

            if (!usable) {
                val context = LocalContext.current
                VideoMessagePanel(
                    icon = if (permissionDenied) FcgIcons.Lock else FcgIcons.Image,
                    title = when {
                        permissionDenied -> "Media access is off"
                        item.accessState != LocalAccessState.ACCESSIBLE -> "File is no longer accessible"
                        else -> "Video unavailable"
                    },
                    message = when {
                        permissionDenied -> "Allow photo and video access to play this video. Nothing is uploaded."
                        item.accessState != LocalAccessState.ACCESSIBLE ->
                            "${GalleryFormatting.accessLabel(item.accessState)}. Return to the gallery and refresh to check again."
                        else -> "This item has no readable local location. The original file was not changed."
                    },
                    modifier = Modifier.weight(1f),
                )
            } else {
                VideoPlaybackArea(
                    item = item,
                    callbacks = callbacks,
                    engineFactory = engineFactory,
                    modifier = Modifier.weight(1f),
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
                        RelationBadge(relation = entry.relation, compact = false)
                        Text(
                            text = GalleryFormatting.dateTime(GalleryDateGrouping.effectiveDate(item))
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
                        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
                    ) {
                        OutlinedButton(
                            onClick = { callbacks.onShareItem(item.id) },
                            enabled = usable,
                            modifier = Modifier.weight(1f).heightIn(min = FcgDimens.touchTarget),
                        ) {
                            Icon(FcgIcons.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(FcgDimens.xs))
                            Text("Share")
                        }
                        Button(
                            onClick = { callbacks.onRequestDeleteItem(item.id) },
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
private fun VideoPlaybackArea(
    item: LocalMediaItem,
    callbacks: GalleryCallbacks,
    engineFactory: VideoEngineFactory,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var retryKey by remember(item.id) { mutableIntStateOf(0) }
    val engine: VideoEngine = remember(item.id, retryKey) { engineFactory(context, item) }
    val savedPosition = remember(item.id) { callbacks.videoPosition(item.id) }

    var playbackState by remember(engine) { mutableStateOf(VideoPlaybackState.IDLE) }
    var playing by remember(engine) { mutableStateOf(false) }
    var error by remember(engine) { mutableStateOf(false) }
    var durationMs by remember(engine) { mutableLongStateOf(item.durationMs ?: 0L) }
    var positionMs by remember(engine) { mutableLongStateOf(savedPosition) }
    var scrubbing by remember(engine) { mutableStateOf(false) }
    var scrubPositionMs by remember(engine) { mutableFloatStateOf(savedPosition.toFloat()) }
    var muted by rememberSaveable(item.id) { mutableStateOf(false) }

    fun persistPosition() {
        val pos = if (scrubbing) scrubPositionMs.toLong() else engine.currentPositionMs()
        positionMs = pos
        callbacks.saveVideoPosition(item.id, pos)
    }

    DisposableEffect(engine) {
        val listener = object : VideoEngineListener {
            override fun onPlaybackStateChanged(state: VideoPlaybackState) {
                playbackState = state
                if (state == VideoPlaybackState.READY) {
                    val engineDuration = engine.durationMs()
                    if (engineDuration > 0L) durationMs = engineDuration
                    if (!scrubbing) positionMs = engine.currentPositionMs()
                } else if (state == VideoPlaybackState.ENDED) {
                    playing = false
                    positionMs = durationMs
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                if (!isPlaying && !scrubbing) {
                    positionMs = engine.currentPositionMs()
                }
            }

            override fun onPlayerError(errorCodeName: String) {
                error = true
                playing = false
                val pos = engine.currentPositionMs()
                positionMs = pos
                callbacks.saveVideoPosition(item.id, pos)
            }
        }
        engine.addListener(listener)
        engine.setMuted(muted)
        if (savedPosition > 0L) engine.seekTo(savedPosition)
        engine.prepare()

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                engine.pause()
                val pos = engine.currentPositionMs()
                positionMs = pos
                callbacks.saveVideoPosition(item.id, pos)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            engine.pause()
            val pos = engine.currentPositionMs()
            callbacks.saveVideoPosition(item.id, pos)
            lifecycleOwner.lifecycle.removeObserver(observer)
            engine.removeListener(listener)
            engine.release()
        }
    }

    LaunchedEffect(engine, playing, scrubbing) {
        while (playing && !scrubbing) {
            positionMs = engine.currentPositionMs()
            delay(POSITION_POLL_MS)
        }
    }

    val displayPosition = if (scrubbing) scrubPositionMs.toLong() else positionMs
    val maxSlider = maxOf(durationMs, 1L).toFloat()
    val sliderValue = displayPosition.toFloat().coerceIn(0f, maxSlider)
    val canControl = !error && playbackState != VideoPlaybackState.IDLE
    val canSeek = canControl && durationMs > 0L

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black),
    ) {
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).also { view -> engine.attachSurfaceView(view) }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (error) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background)
                    .padding(FcgDimens.lg),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = FcgIcons.Image,
                    contentDescription = null,
                    tint = colors.onSurfaceMuted,
                    modifier = Modifier.size(48.dp),
                )
                Spacer(Modifier.size(FcgDimens.sm))
                Text(
                    text = "Video couldn't be played",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.size(FcgDimens.xxs))
                Text(
                    text = "The file may be corrupt or use an unsupported format. The original file was not changed.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceMuted,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.size(FcgDimens.sm))
                Button(
                    onClick = { retryKey++ },
                    modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                ) { Text("Retry") }
            }
        } else if (playbackState == VideoPlaybackState.IDLE || playbackState == VideoPlaybackState.BUFFERING) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(40.dp),
                    color = Color.White,
                    strokeWidth = 3.dp,
                )
                Spacer(Modifier.size(FcgDimens.sm))
                Text(
                    text = if (playbackState == VideoPlaybackState.BUFFERING) "Buffering…" else "Preparing video…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(horizontal = FcgDimens.sm, vertical = FcgDimens.xs),
            verticalArrangement = Arrangement.spacedBy(FcgDimens.xxs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            ) {
                IconButton(
                    onClick = {
                        if (playing) {
                            engine.pause()
                        } else if (canControl) {
                            if (playbackState == VideoPlaybackState.ENDED) {
                                engine.seekTo(0L)
                                positionMs = 0L
                            }
                            engine.play()
                        }
                    },
                    enabled = canControl,
                    modifier = Modifier.size(FcgDimens.touchTarget),
                ) {
                    Icon(
                        imageVector = if (playing) FcgIcons.PauseFill else FcgIcons.PlayArrowFill,
                        contentDescription = if (playing) "Pause video" else "Play video",
                        tint = if (canControl) Color.White else Color.White.copy(alpha = 0.45f),
                        modifier = Modifier.size(FcgDimens.iconSize),
                    )
                }
                Text(
                    text = "${GalleryFormatting.duration(displayPosition)} / ${
                        if (durationMs > 0L) GalleryFormatting.duration(durationMs) else "--:--"
                    }",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = {
                        muted = !muted
                        engine.setMuted(muted)
                    },
                    enabled = canControl,
                    modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                ) {
                    Text(
                        text = if (muted) "Unmute" else "Mute",
                        color = if (canControl) Color.White else Color.White.copy(alpha = 0.45f),
                    )
                }
            }
            Slider(
                value = sliderValue,
                onValueChange = { value ->
                    scrubbing = true
                    scrubPositionMs = value
                },
                onValueChangeFinished = {
                    val target = scrubPositionMs.toLong().coerceAtLeast(0L)
                    scrubbing = false
                    positionMs = target
                    engine.seekTo(target)
                    callbacks.saveVideoPosition(item.id, target)
                },
                valueRange = 0f..maxSlider,
                enabled = canSeek,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentDescription = "Seek video position"
                        stateDescription = "${
                            GalleryFormatting.duration(displayPosition)
                        } of ${
                            if (durationMs > 0L) GalleryFormatting.duration(durationMs) else "unknown duration"
                        }"
                    },
            )
        }
    }
}

@Composable
private fun VideoMessagePanel(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    Column(
        modifier = modifier.fillMaxWidth().padding(FcgDimens.lg),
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
    }
}

private const val POSITION_POLL_MS = 250L
