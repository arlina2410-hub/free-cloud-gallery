package com.fcg.app.ui.local

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PhotoZoomMathTest {
    @Test
    fun scaleIsClampedBetweenMinAndMax() {
        assertThat(PhotoZoomMath.clampScale(0.2f)).isEqualTo(1f)
        assertThat(PhotoZoomMath.clampScale(1f)).isEqualTo(1f)
        assertThat(PhotoZoomMath.clampScale(3f)).isEqualTo(3f)
        assertThat(PhotoZoomMath.clampScale(50f)).isEqualTo(5f)
    }

    @Test
    fun offsetIsClampedToScaledBoundsAndResetAtMinScale() {
        assertThat(PhotoZoomMath.clampOffset(Offset(500f, -500f), 1f, 1000f, 2000f))
            .isEqualTo(Offset.Zero)
        val clamped = PhotoZoomMath.clampOffset(Offset(500f, -500f), 2f, 1000f, 2000f)
        assertThat(clamped.x).isEqualTo(500f)
        assertThat(clamped.y).isEqualTo(-500f)
        val clampedTight = PhotoZoomMath.clampOffset(Offset(5000f, -5000f), 3f, 1000f, 2000f)
        assertThat(clampedTight.x).isEqualTo(1000f)
        assertThat(clampedTight.y).isEqualTo(-2000f)
        assertThat(PhotoZoomMath.clampOffset(Offset(10f, 10f), 2f, 0f, 0f)).isEqualTo(Offset.Zero)
    }

    @Test
    fun doubleTapZoomsTowardTapAndSecondDoubleTapResets() {
        val (scale, offset) = PhotoZoomMath.doubleTap(1f, 1000f, 2000f, Offset(750f, 1250f))
        assertThat(scale).isEqualTo(PhotoZoomMath.DOUBLE_TAP_SCALE)
        // Tap point is bottom-right of center; zooming around it translates the image up-left.
        assertThat(offset.x).isLessThan(0f)
        assertThat(offset.y).isLessThan(0f)

        val (resetScale, resetOffset) = PhotoZoomMath.doubleTap(scale, 1000f, 2000f, Offset(750f, 1250f))
        assertThat(resetScale).isEqualTo(1f)
        assertThat(resetOffset).isEqualTo(Offset.Zero)
    }

    @Test
    fun transformHonorsZoomLimitsAndKeepsBounds() {
        val (zoomedScale, zoomedOffset) = PhotoZoomMath.transform(
            currentScale = 2f,
            currentOffset = Offset.Zero,
            width = 1000f,
            height = 1000f,
            centroid = Offset(500f, 500f),
            pan = Offset(100f, 0f),
            zoom = 10f,
        )
        assertThat(zoomedScale).isEqualTo(5f)
        assertThat(zoomedOffset.x).isAtMost(2000f)

        val (minScale, minOffset) = PhotoZoomMath.transform(
            currentScale = 2f,
            currentOffset = Offset(300f, -200f),
            width = 1000f,
            height = 1000f,
            centroid = Offset(500f, 500f),
            pan = Offset.Zero,
            zoom = 0.01f,
        )
        assertThat(minScale).isEqualTo(1f)
        assertThat(minOffset).isEqualTo(Offset.Zero)
    }

    @Test
    fun zoomStateButtonsStepAndResetWithinBounds() {
        val state = PhotoZoomState()
        state.containerSize = IntSize(1000, 2000)
        assertThat(state.canZoomIn).isTrue()
        assertThat(state.canZoomOut).isFalse()
        state.zoomIn()
        assertThat(state.scale).isEqualTo(1.5f)
        assertThat(state.canZoomOut).isTrue()
        repeat(20) { state.zoomIn() }
        assertThat(state.scale).isEqualTo(PhotoZoomMath.MAX_SCALE)
        assertThat(state.canZoomIn).isFalse()
        state.zoomOut()
        assertThat(state.scale).isEqualTo(4.5f)
        state.reset()
        assertThat(state.scale).isEqualTo(1f)
        assertThat(state.offset).isEqualTo(Offset.Zero)
    }
}
