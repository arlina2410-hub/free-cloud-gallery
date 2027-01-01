package com.fcg.core.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.fcg.core.model.PreviewThumbnail
import com.fcg.core.model.PreviewThumbnailGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Generates a small bounded JPEG preview from an original image stream using Android's platform
 * decoder. The original is only read; it is never modified, persisted or replaced. Non-image or
 * undecodable content returns null so upload can proceed without a preview.
 */
class AndroidPreviewThumbnailGenerator(
    private val maxDimension: Int = PreviewThumbnail.MAX_DIMENSION,
) : PreviewThumbnailGenerator {
    init {
        require(maxDimension in 16..PreviewThumbnail.MAX_DIMENSION) {
            "maxDimension must be between 16 and ${PreviewThumbnail.MAX_DIMENSION}"
        }
    }

    override suspend fun generate(
        mimeType: String?,
        openOriginalStream: suspend () -> InputStream?,
    ): PreviewThumbnail? = withContext(Dispatchers.IO) {
        if (mimeType != null && !mimeType.startsWith("image/", ignoreCase = true)) return@withContext null
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val streamForBounds = openOriginalStream() ?: return@withContext null
            streamForBounds.use { input ->
                BitmapFactory.decodeStream(input, null, bounds)
            }
            val rawWidth = bounds.outWidth
            val rawHeight = bounds.outHeight
            if (rawWidth <= 0 || rawHeight <= 0) return@withContext null

            var sampleSize = 1
            val longest = max(rawWidth, rawHeight)
            while (longest / (sampleSize * 2) >= maxDimension) {
                sampleSize *= 2
            }
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val streamForDecode = openOriginalStream() ?: return@withContext null
            val decoded = streamForDecode.use { input ->
                BitmapFactory.decodeStream(input, null, decodeOptions)
            } ?: return@withContext null

            val orientation = runCatching {
                val streamForExif = openOriginalStream() ?: return@runCatching ExifInterface.ORIENTATION_NORMAL
                streamForExif.use { input ->
                    ExifInterface(input).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                }
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            val transformed = orientAndScale(decoded, orientation, maxDimension) ?: return@withContext null
            if (transformed !== decoded && !decoded.isRecycled) decoded.recycle()
            compressBounded(transformed)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    private fun compressBounded(transformed: Bitmap): PreviewThumbnail? {
        var current = transformed
        try {
            var dimension = maxDimension
            val minimumDimension = minOf(MIN_FALLBACK_DIMENSION, maxDimension)
            while (dimension >= minimumDimension) {
                for (quality in QUALITY_STEPS) {
                    val output = ByteArrayOutputStream()
                    if (!current.compress(Bitmap.CompressFormat.JPEG, quality, output)) continue
                    val bytes = output.toByteArray()
                    if (bytes.isNotEmpty() && bytes.size <= PreviewThumbnail.MAX_BYTES) {
                        return PreviewThumbnail(
                            bytes = bytes,
                            mimeType = PreviewThumbnail.MIME_JPEG,
                            width = current.width.coerceIn(1, PreviewThumbnail.MAX_DIMENSION),
                            height = current.height.coerceIn(1, PreviewThumbnail.MAX_DIMENSION),
                        )
                    }
                }
                val nextDimension = (dimension * 3) / 4
                if (nextDimension < minimumDimension || nextDimension == dimension) break
                val next = orientAndScale(transformed, ExifInterface.ORIENTATION_NORMAL, nextDimension)
                    ?: return null
                if (current !== transformed) current.recycle()
                current = next
                dimension = nextDimension
            }
            return null
        } finally {
            if (current !== transformed && !current.isRecycled) current.recycle()
            if (!transformed.isRecycled) transformed.recycle()
        }
    }

    private fun orientAndScale(source: Bitmap, orientation: Int, maxDimension: Int): Bitmap? {
        val scale = minOf(1f, maxDimension.toFloat() / maxOf(source.width, source.height))
        val matrix = Matrix()
        matrix.postScale(scale, scale)
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> Unit
        }
        val target = targetDimensions(source.width, source.height, orientation, maxDimension)
        val matrixChanged = !matrix.isIdentity
        if (!matrixChanged && source.width == target.width && source.height == target.height) {
            return source
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    internal data class TargetDimensions(val width: Int, val height: Int)

    private companion object {
        const val MIN_FALLBACK_DIMENSION = 64
        val QUALITY_STEPS = intArrayOf(82, 70, 58, 46)

        fun targetDimensions(
            width: Int,
            height: Int,
            orientation: Int,
            maxDimension: Int,
        ): TargetDimensions {
            val scale = minOf(1f, maxDimension.toFloat() / maxOf(width, height))
            val scaledWidth = (width * scale).roundToInt().coerceAtLeast(1)
            val scaledHeight = (height * scale).roundToInt().coerceAtLeast(1)
            val rotated = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                orientation == ExifInterface.ORIENTATION_TRANSVERSE
            return if (rotated) {
                TargetDimensions(scaledHeight, scaledWidth)
            } else {
                TargetDimensions(scaledWidth, scaledHeight)
            }
        }
    }

    internal fun targetDimensionsForTest(
        width: Int,
        height: Int,
        orientation: Int,
        maxDimension: Int = this.maxDimension,
    ): TargetDimensions = targetDimensions(width, height, orientation, maxDimension)
}
