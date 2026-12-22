package com.fcg.core.telegramtdlib

import com.fcg.core.model.ArchiveMarkerCodec

/**
 * FCG document captions carry the existing archive marker on the first line and a separate
 * client-token line used only for ambiguous-upload reconciliation. Both are non-sensitive protocol
 * data; no credentials, local paths or media content are included.
 */
internal object TdlibCaption {
    const val TOKEN_PREFIX = "FCG-TOKEN="
    const val MAX_CAPTION_LENGTH = 1024
    private val TOKEN_PATTERN = Regex("^[^\\u0000-\\u001f\\u007f]{1,160}$")
    private val TOKEN_LINE_PREFIX = TOKEN_PREFIX

    fun build(marker: String, clientToken: String): String? {
        if (marker.isBlank() || marker != marker.trim()) return null
        if (marker.any { it == '\n' || it == '\r' || it.code < 0x20 || it.code == 0x7f }) return null
        if (ArchiveMarkerCodec.decode(marker) == null) return null
        if (!TOKEN_PATTERN.matches(clientToken)) return null
        val caption = "$marker\n$TOKEN_LINE_PREFIX$clientToken"
        if (caption.length > MAX_CAPTION_LENGTH) return null
        return caption
    }

    fun firstLine(caption: String?): String? {
        val text = caption ?: return null
        return text.lineSequence().firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun containsExactToken(caption: String?, clientToken: String): Boolean {
        if (caption == null || clientToken.isBlank()) return false
        val expected = "$TOKEN_LINE_PREFIX$clientToken"
        return caption.lineSequence().drop(1).any { it == expected }
    }

    fun markerFrom(caption: String?): String? {
        val first = firstLine(caption) ?: return null
        return first.takeIf { ArchiveMarkerCodec.decode(it) != null }
    }
}
