package com.fcg.core.media

import androidx.exifinterface.media.ExifInterface
import java.io.InputStream
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Parses EXIF datetime strings ("yyyy:MM:dd HH:mm:ss"). EXIF timestamps carry no timezone, so FCG
 * interprets them as UTC deterministically rather than silently using the device timezone.
 */
object ExifDateParser {
    private const val PATTERN = "yyyy:MM:dd HH:mm:ss"

    fun parse(raw: String?): Long? {
        if (raw == null) return null
        val trimmed = raw.trim()
        if (trimmed.length != PATTERN.length) return null
        val format = SimpleDateFormat(PATTERN, Locale.US).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val position = ParsePosition(0)
        val parsed = format.parse(trimmed, position) ?: return null
        if (position.index != trimmed.length) return null
        return parsed.time
    }
}

object ExifMetadataReader {
    /**
     * Best-effort capture-date extraction from an image stream. Never throws on malformed or
     * unsupported input; local discovery continues with a null capture date in that case.
     */
    fun readCaptureDateMillis(input: InputStream): Long? {
        return try {
            val exif = ExifInterface(input)
            val original = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            val fallback = exif.getAttribute(ExifInterface.TAG_DATETIME)
            ExifDateParser.parse(original) ?: ExifDateParser.parse(fallback)
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
    }
}
