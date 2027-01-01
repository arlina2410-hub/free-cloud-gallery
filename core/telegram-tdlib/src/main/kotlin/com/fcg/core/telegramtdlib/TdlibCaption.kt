package com.fcg.core.telegramtdlib

import com.fcg.core.model.ArchiveMarkerCodec
import org.drinkless.tdlib.TdApi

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

    /**
     * Builds the same exact marker/token text wrapped in one TDLib spoiler entity. TDLib 1.8.72
     * has no hidden caption-metadata field; a spoiler entity keeps the exact plain caption text
     * needed for archive discovery, exact-token reconciliation and restore while obscuring it in
     * Telegram clients that support spoilers. Offsets/length are UTF-16 code units, matching
     * Kotlin string indices and TDLib's TextEntity contract.
     */
    fun formatted(marker: String, clientToken: String): TdApi.FormattedText? {
        val caption = build(marker, clientToken) ?: return null
        return TdApi.FormattedText(
            caption,
            arrayOf(TdApi.TextEntity(0, caption.length, TdApi.TextEntityTypeSpoiler())),
        )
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
