package com.fcg.core.model

object RestoreFileNamePolicy {
    private const val MAX_UTF8_BYTES = 220

    /** Conservative check for filenames that may be written to local storage. */
    fun isSafeFileName(name: String): Boolean {
        if (name.isBlank() || name == "." || name == "..") return false
        if (name.startsWith(" ") || name.endsWith(" ") || name.endsWith(".")) return false
        if (name.contains('/') || name.contains('\\') || name.contains('\u0000')) return false
        if (name.any { it.code < 0x20 || it.code == 0x7f }) return false
        if (name.toByteArray(Charsets.UTF_8).size > MAX_UTF8_BYTES) return false
        return true
    }

    /**
     * Produces a safe basename from untrusted remote metadata. Path components are discarded and
     * traversal/control characters are neutralized. The original display name stored in the remote
     * record is not modified.
     */
    fun sanitize(proposed: String, fallback: String = "fcg_restored"): String {
        val crudelyTrimmed = proposed.trim().trim('"')
        val base = crudelyTrimmed
            .replace('\\', '/')
            .substringAfterLast('/')
            .filterNot { it.code < 0x20 || it.code == 0x7f || it == '\u0000' }
            .replace(':', '_')
            .trim()
        var candidate = base.ifBlank { fallback }
        if (candidate == "." || candidate == "..") candidate = fallback
        candidate = candidate.trimEnd('.', ' ').ifBlank { fallback }
        candidate = truncatePreservingExtension(candidate)
        return if (isSafeFileName(candidate)) candidate else fallback
    }

    /** Avoids duplicate local filenames on repeated restores unless an explicit duplicate was requested. */
    fun uniqueName(proposed: String, existingNames: Set<String>): String {
        val sanitized = sanitize(proposed)
        val existingLower = existingNames.map { it.lowercase() }.toSet()
        if (sanitized.lowercase() !in existingLower) return sanitized
        val (stem, extension) = splitExtension(sanitized)
        var counter = 2
        while (true) {
            val suffix = " ($counter)"
            val maxStemBytes = MAX_UTF8_BYTES - suffix.toByteArray(Charsets.UTF_8).size -
                extension.toByteArray(Charsets.UTF_8).size
            val truncatedStem = truncateUtf8(stem, maxStemBytes.coerceAtLeast(1))
            val candidate = truncatedStem + suffix + extension
            if (candidate.lowercase() !in existingLower) return candidate
            counter++
            if (counter > 10_000) return candidate
        }
    }

    fun splitExtension(name: String): Pair<String, String> {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return name to ""
        return name.substring(0, dot) to name.substring(dot)
    }

    private fun truncatePreservingExtension(name: String): String {
        if (name.toByteArray(Charsets.UTF_8).size <= MAX_UTF8_BYTES) return name
        val (stem, extension) = splitExtension(name)
        val extBytes = extension.toByteArray(Charsets.UTF_8).size
        val safeExtension = if (extBytes <= 32) extension else ""
        val allowedStem = (MAX_UTF8_BYTES - safeExtension.toByteArray(Charsets.UTF_8).size).coerceAtLeast(1)
        return truncateUtf8(stem, allowedStem) + safeExtension
    }

    private fun truncateUtf8(value: String, maxBytes: Int): String {
        if (value.toByteArray(Charsets.UTF_8).size <= maxBytes) return value
        val builder = StringBuilder()
        var used = 0
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val piece = String(Character.toChars(codePoint))
            val pieceBytes = piece.toByteArray(Charsets.UTF_8).size
            if (used + pieceBytes > maxBytes) break
            builder.append(piece)
            used += pieceBytes
            index += Character.charCount(codePoint)
        }
        return builder.toString().ifBlank { "_" }
    }
}
