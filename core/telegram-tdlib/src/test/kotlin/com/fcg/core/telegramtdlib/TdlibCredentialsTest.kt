package com.fcg.core.telegramtdlib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TdlibCredentialsTest {
    @Test
    fun `valid credentials parse and redact the hash`() {
        val credentials = TdlibCredentials.from("123456", "0123456789abcdef0123456789abcdef")
        requireNotNull(credentials)
        assertEquals(123456, credentials.apiId)
        assertEquals("0123456789abcdef0123456789abcdef", credentials.apiHash)
        val text = credentials.toString()
        assertTrue(text.contains("apiId=123456"))
        assertFalse(text.contains("0123456789abcdef0123456789abcdef"))
        assertTrue(text.contains("redacted"))
    }

    @Test
    fun `missing or blank credentials fail closed`() {
        assertNull(TdlibCredentials.from(null, null))
        assertNull(TdlibCredentials.from("", ""))
        assertNull(TdlibCredentials.from("123456", ""))
        assertNull(TdlibCredentials.from("", "0123456789abcdef0123456789abcdef"))
    }

    @Test
    fun `invalid credentials fail closed`() {
        assertNull(TdlibCredentials.from("abc", "0123456789abcdef0123456789abcdef"))
        assertNull(TdlibCredentials.from("0", "0123456789abcdef0123456789abcdef"))
        assertNull(TdlibCredentials.from("-5", "0123456789abcdef0123456789abcdef"))
        assertNull(TdlibCredentials.from("123456", "not-a-hash"))
        assertNull(TdlibCredentials.from("123456", "0123456789abcdef0123456789abcde"))
        assertNull(TdlibCredentials.from("123456", "0123456789abcdef0123456789abcdef00"))
        assertNull(TdlibCredentials.from("123456", "z123456789abcdef0123456789abcdef"))
    }

    @Test
    fun `surrounding whitespace is tolerated but never stored`() {
        val credentials = requireNotNull(
            TdlibCredentials.from(" 123456 ", " 0123456789ABCDEF0123456789ABCDEF "),
        )
        assertEquals(123456, credentials.apiId)
        assertEquals("0123456789ABCDEF0123456789ABCDEF", credentials.apiHash)
    }
}
