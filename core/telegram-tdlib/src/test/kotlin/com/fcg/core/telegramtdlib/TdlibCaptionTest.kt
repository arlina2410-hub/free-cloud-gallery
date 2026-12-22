package com.fcg.core.telegramtdlib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TdlibCaptionTest {
    private val marker = TdlibTestData.marker()
    private val token = "fcg-upload-0123456789abcdef"

    @Test
    fun `caption keeps marker on the first line and exact token on the second`() {
        val caption = requireNotNull(TdlibCaption.build(marker, token))
        assertEquals(marker, caption.lineSequence().first())
        assertEquals("FCG-TOKEN=$token", caption.lineSequence().elementAt(1))
        assertTrue(TdlibCaption.containsExactToken(caption, token))
        assertEquals(marker, TdlibCaption.markerFrom(caption))
        assertNotNull(com.fcg.core.model.ArchiveMarkerCodec.decode(TdlibCaption.markerFrom(caption)))
        assertTrue(caption.length <= TdlibCaption.MAX_CAPTION_LENGTH)
    }

    @Test
    fun `token matching is exact and never a substring`() {
        val caption = requireNotNull(TdlibCaption.build(marker, token))
        assertFalse(TdlibCaption.containsExactToken(caption, token + "x"))
        assertFalse(TdlibCaption.containsExactToken(caption, "fcg-upload-0123456789abcde"))
        assertFalse(TdlibCaption.containsExactToken(caption, ""))
        assertFalse(TdlibCaption.containsExactToken(null, token))
    }

    @Test
    fun `invalid markers and tokens are rejected`() {
        assertNull(TdlibCaption.build("not-a-marker", token))
        assertNull(TdlibCaption.build("", token))
        assertNull(TdlibCaption.build("FCG1|bad", token))
        assertNull(TdlibCaption.build("$marker\ninjected", token))
        assertNull(TdlibCaption.build(marker, ""))
        assertNull(TdlibCaption.build(marker, "bad\nline"))
        assertNull(TdlibCaption.build(marker, "x".repeat(161)))
    }

    @Test
    fun `combined caption respects the Telegram caption limit`() {
        val name = "n".repeat(280)
        val longMarker = TdlibTestData.marker(name = name)
        assertTrue(longMarker.length <= 1024)
        val caption = TdlibCaption.build(longMarker, "t".repeat(160))
        // The marker itself can be long enough that marker + token line exceeds 1024 characters.
        if (longMarker.length + 1 + "FCG-TOKEN=".length + 160 > TdlibCaption.MAX_CAPTION_LENGTH) {
            assertNull(caption)
        } else {
            assertNotNull(caption)
        }
    }

    @Test
    fun `first line extraction tolerates missing or blank captions`() {
        assertNull(TdlibCaption.firstLine(null))
        assertNull(TdlibCaption.firstLine(""))
        assertNull(TdlibCaption.firstLine("   \nsecond"))
        assertEquals("hello", TdlibCaption.firstLine(" hello \nsecond"))
    }
}
