package com.fcg.core.media

import android.graphics.Bitmap
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import com.fcg.core.model.PreviewThumbnail
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AndroidPreviewThumbnailGeneratorTest {
    private fun jpegBytes(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(32, 128, 192))
        val raw = ByteArrayOutputStream().use { output ->
            assertThat(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output)).isTrue()
            output.toByteArray()
        }
        bitmap.recycle()
        return raw
    }

    @Test
    fun generatesBoundedJpegPreviewFromLargeImageWithoutModifyingOriginalBytes() = runTest {
        val original = jpegBytes(1280, 720)
        val immutableCopy = original.copyOf()
        var opens = 0
        val generator = AndroidPreviewThumbnailGenerator()

        val preview = generator.generate("image/jpeg") {
            opens++
            ByteArrayInputStream(original)
        }

        assertThat(preview).isNotNull()
        preview!!
        assertThat(preview.mimeType).isEqualTo(PreviewThumbnail.MIME_JPEG)
        assertThat(preview.width).isAtMost(PreviewThumbnail.MAX_DIMENSION)
        assertThat(preview.height).isAtMost(PreviewThumbnail.MAX_DIMENSION)
        assertThat(preview.bytes.size).isIn(1..PreviewThumbnail.MAX_BYTES)
        val ratio = preview.width.toFloat() / preview.height.toFloat()
        assertThat(ratio).isWithin(0.05f).of(1280f / 720f)
        assertThat(opens).isAtLeast(2)
        assertThat(original).isEqualTo(immutableCopy)
    }

    @Test
    fun exifOrientationPlanSwapsDimensionsForQuarterTurnsAndTransposesOnly() {
        val generator = AndroidPreviewThumbnailGenerator(maxDimension = 320)

        val normal = generator.targetDimensionsForTest(1200, 600, ExifInterface.ORIENTATION_NORMAL)
        assertThat(normal.width).isEqualTo(320)
        assertThat(normal.height).isEqualTo(160)

        val rotate90 = generator.targetDimensionsForTest(1200, 600, ExifInterface.ORIENTATION_ROTATE_90)
        assertThat(rotate90.width).isEqualTo(160)
        assertThat(rotate90.height).isEqualTo(320)

        val rotate270 = generator.targetDimensionsForTest(600, 1200, ExifInterface.ORIENTATION_ROTATE_270)
        assertThat(rotate270.width).isEqualTo(320)
        assertThat(rotate270.height).isEqualTo(160)

        val transpose = generator.targetDimensionsForTest(1200, 600, ExifInterface.ORIENTATION_TRANSPOSE)
        assertThat(transpose).isEqualTo(rotate90)
        val transverse = generator.targetDimensionsForTest(1200, 600, ExifInterface.ORIENTATION_TRANSVERSE)
        assertThat(transverse).isEqualTo(rotate90)

        val rotate180 = generator.targetDimensionsForTest(1200, 600, ExifInterface.ORIENTATION_ROTATE_180)
        assertThat(rotate180).isEqualTo(normal)
        val flip = generator.targetDimensionsForTest(1200, 600, ExifInterface.ORIENTATION_FLIP_HORIZONTAL)
        assertThat(flip).isEqualTo(normal)
    }

    @Test
    fun nonImageNullAndMalformedContentReturnNullWithoutAlteringOrUploadingBytes() = runTest {
        val generator = AndroidPreviewThumbnailGenerator()
        var opens = 0
        val video = generator.generate("video/mp4") {
            opens++
            ByteArrayInputStream("not an image".toByteArray())
        }
        assertThat(video).isNull()
        assertThat(opens).isEqualTo(0)

        val missing = generator.generate("image/jpeg") { null }
        assertThat(missing).isNull()

        val malformed = generator.generate("image/jpeg") {
            ByteArrayInputStream("definitely not a jpeg".toByteArray())
        }
        assertThat(malformed).isNull()

        val failing = generator.generate("image/jpeg") {
            throw IllegalStateException("stream unavailable")
        }
        assertThat(failing).isNull()

        val tiny = generator.generate("image/jpeg") {
            ByteArrayInputStream(jpegBytes(1, 1))
        }!!
        assertThat(tiny.width).isEqualTo(1)
        assertThat(tiny.height).isEqualTo(1)
        assertThat(tiny.bytes.size).isAtMost(PreviewThumbnail.MAX_BYTES)
    }

    @Test
    fun cancellationFromSourceStreamIsNotSwallowed() = runTest {
        val generator = AndroidPreviewThumbnailGenerator()
        var thrown: Throwable? = null
        try {
            generator.generate("image/jpeg") {
                throw CancellationException("cancelled")
            }
        } catch (e: Throwable) {
            thrown = e
        }
        assertThat(thrown).isInstanceOf(CancellationException::class.java)
    }
}
