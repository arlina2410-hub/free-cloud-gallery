package com.fcg.app.ui.local

import android.content.Context
import android.view.SurfaceView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fcg.app.testItem
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalBackupRelation
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private class FakeVideoEngine : VideoEngine {
    var listener: VideoEngineListener? = null
    var prepared = 0
    var played = 0
    var paused = 0
    var mutedCalls = ArrayList<Boolean>()
    var seeks = ArrayList<Long>()
    var released = 0
    var position = 0L
    var duration = 60_000L
    var surfaceAttached = false

    override fun addListener(listener: VideoEngineListener) {
        this.listener = listener
    }

    override fun removeListener(listener: VideoEngineListener) {
        if (this.listener === listener) this.listener = null
    }

    override fun attachSurfaceView(view: SurfaceView) {
        surfaceAttached = true
    }

    override fun prepare() {
        prepared++
    }

    override fun play() {
        played++
    }

    override fun pause() {
        paused++
    }

    override fun seekTo(positionMs: Long) {
        seeks += positionMs
        position = positionMs
    }

    override fun setMuted(muted: Boolean) {
        mutedCalls += muted
    }

    override fun currentPositionMs(): Long = position

    override fun durationMs(): Long = duration

    override fun release() {
        released++
    }

    fun emitState(state: VideoPlaybackState) = listener?.onPlaybackStateChanged(state)
    fun emitPlaying(playing: Boolean) = listener?.onIsPlayingChanged(playing)
    fun emitError() = listener?.onPlayerError("ERROR_CODE_DECODING_FAILED")
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class VideoPlayerScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private fun entry(
        item: LocalMediaItem,
        relation: LocalBackupRelation = LocalBackupRelation.NOT_BACKED_UP,
    ) = PlayerState(LocalMediaEntryUi(item, relation))

    @Test
    fun playerPreparesRestoresPositionAndExposesWorkingComposeControls() {
        val item = testItem("lm_v", "clip.mp4", mime = "video/mp4", durationMs = 90_000L)
        val saved = HashMap<LocalMediaId, Long>()
        saved[item.id] = 12_000L
        var closed = 0
        var createdEngine: FakeVideoEngine? = null
        val callbacks = GalleryCallbacks(
            onClosePlayer = { closed++ },
            videoPosition = { saved[it] ?: 0L },
            saveVideoPosition = { id, pos -> saved[id] = pos },
        )
        rule.setContent {
            FcgTheme(darkTheme = false) {
                VideoPlayerScreen(
                    player = entry(item, LocalBackupRelation.BACKED_UP),
                    permissionDenied = false,
                    callbacks = callbacks,
                    engineFactory = { _: Context, _: LocalMediaItem ->
                        FakeVideoEngine().also { createdEngine = it }
                    },
                )
            }
        }
        rule.waitForIdle()
        val engine = createdEngine!!
        assertThat(engine.prepared).isEqualTo(1)
        assertThat(engine.seeks).containsExactly(12_000L)
        assertThat(engine.surfaceAttached).isTrue()
        rule.onNodeWithText("clip.mp4").assertExists()
        rule.onNodeWithText("Backed up").assertExists()

        // Idle preparation state disables play until the engine reports READY.
        rule.onNodeWithContentDescription("Play video").assertExists()
        rule.runOnIdle { engine.emitState(VideoPlaybackState.BUFFERING) }
        rule.onNodeWithText("Buffering…").assertExists()
        rule.runOnIdle {
            engine.duration = 90_000L
            engine.emitState(VideoPlaybackState.READY)
        }
        rule.onNodeWithContentDescription("Play video").performClick()
        assertThat(engine.played).isEqualTo(1)
        rule.runOnIdle { engine.emitPlaying(true) }
        rule.onNodeWithContentDescription("Pause video").performClick()
        assertThat(engine.paused).isAtLeast(1)

        rule.onNodeWithText("Mute").performClick()
        assertThat(engine.mutedCalls.last()).isTrue()
        rule.onNodeWithText("Unmute").performClick()
        assertThat(engine.mutedCalls.last()).isFalse()

        rule.onNodeWithContentDescription("Back to gallery").performClick()
        assertThat(closed).isEqualTo(1)
        rule.onNodeWithContentDescription("Video details").assertExists()
        rule.onNodeWithContentDescription("Hide video").assertExists()
    }

    @Test
    fun playbackErrorShowsTruthfulPanelAndRetryCreatesFreshEngine() {
        val item = testItem("lm_v", "broken.mp4", mime = "video/mp4")
        val engines = ArrayList<FakeVideoEngine>()
        val callbacks = GalleryCallbacks()
        rule.setContent {
            FcgTheme(darkTheme = false) {
                VideoPlayerScreen(
                    player = entry(item),
                    permissionDenied = false,
                    callbacks = callbacks,
                    engineFactory = { _: Context, _: LocalMediaItem ->
                        FakeVideoEngine().also { engines += it }
                    },
                )
            }
        }
        rule.waitForIdle()
        assertThat(engines).hasSize(1)
        rule.runOnIdle {
            engines[0].emitState(VideoPlaybackState.READY)
            engines[0].emitError()
        }
        rule.onNodeWithText("Video couldn't be played").assertExists()
        rule.onNodeWithText("The file may be corrupt or use an unsupported format. The original file was not changed.")
            .assertExists()
        rule.onNodeWithText("Retry").performClick()
        rule.waitForIdle()
        assertThat(engines).hasSize(2)
        assertThat(engines[1].prepared).isEqualTo(1)
        assertThat(engines[0].released).isEqualTo(1)
    }

    @Test
    fun permissionDeniedAndMissingVideoShowReasonInsteadOfPlayer() {
        val item = testItem("lm_v", "clip.mp4", mime = "video/mp4")
        val missing = testItem("lm_m", "missing.mp4", mime = "video/mp4", access = LocalAccessState.MISSING)
        var share = 0
        val callbacks = GalleryCallbacks(onShareItem = { share++ })
        var denied by mutableStateOf(true)
        var current by mutableStateOf(item)
        rule.setContent {
            FcgTheme(darkTheme = false) {
                VideoPlayerScreen(
                    player = entry(current),
                    permissionDenied = denied,
                    callbacks = callbacks,
                    engineFactory = { _: Context, _: LocalMediaItem -> error("engine must not be created") },
                )
            }
        }
        rule.onNodeWithText("Media access is off").assertExists()
        rule.onNodeWithText("Share").performClick()
        assertThat(share).isEqualTo(0)

        rule.runOnIdle {
            current = missing
            denied = false
        }
        rule.onNodeWithText("File is no longer accessible").assertExists()
        rule.onNodeWithText("Share").performClick()
        assertThat(share).isEqualTo(0)
    }
}
