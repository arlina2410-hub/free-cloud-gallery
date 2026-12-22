package com.fcg.core.telegramtdlib

import com.fcg.core.model.ErrorCategory
import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TdlibErrorsTest {
    @Test
    fun `flood wait maps to retryable rate limit with seconds`() {
        val error = TdlibErrors.fromTdlib(420, "FLOOD_WAIT_42")
        assertEquals(ErrorCategory.REMOTE_RATE_LIMIT, error.category)
        assertEquals(42L, error.retryAfterSeconds)
        assertFalse(error.safeDetail.orEmpty().contains("FLOOD_WAIT"))
    }

    @Test
    fun `authorization failures map without exposing raw text`() {
        val unregistered = TdlibErrors.fromTdlib(401, "AUTH_KEY_UNREGISTERED")
        assertEquals(ErrorCategory.SESSION_EXPIRED, unregistered.category)
        assertFalse(unregistered.safeDetail.orEmpty().contains("AUTH_KEY_UNREGISTERED"))

        val revoked = TdlibErrors.fromTdlib(401, "SESSION_REVOKED")
        assertEquals(ErrorCategory.SESSION_REVOKED, revoked.category)
        assertFalse(revoked.safeDetail.orEmpty().contains("SESSION_REVOKED"))

        val required = TdlibErrors.fromTdlib(401, "Unauthorized")
        assertEquals(ErrorCategory.AUTH_REQUIRED, required.category)
    }

    @Test
    fun `file size and destination failures map to product categories`() {
        assertEquals(
            ErrorCategory.FILE_TOO_LARGE,
            TdlibErrors.fromTdlib(400, "FILE_TOO_BIG").category,
        )
        assertEquals(
            ErrorCategory.REMOTE_UNAVAILABLE,
            TdlibErrors.fromTdlib(404, "Message not found").category,
        )
        assertEquals(
            ErrorCategory.DESTINATION_UNAVAILABLE,
            TdlibErrors.fromTdlib(403, "Forbidden").category,
        )
        assertEquals(
            ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
            TdlibErrors.fromTdlib(400, "Invalid file").category,
        )
        assertEquals(
            ErrorCategory.TRANSIENT_SERVICE,
            TdlibErrors.fromTdlib(500, "Internal server error").category,
        )
    }

    @Test
    fun `send exceptions use typed error and retryAfter`() {
        val error = TdlibErrors.toGatewayError(
            TdlibSendException(TdApi.Error(429, "Too Many Requests"), retryAfterSeconds = 17),
        )
        assertEquals(ErrorCategory.REMOTE_RATE_LIMIT, error.category)
        assertEquals(17L, error.retryAfterSeconds)
        assertFalse(error.safeDetail.orEmpty().contains("Too Many Requests"))
    }

    @Test
    fun `transport and timeout failures are retryable and redacted`() {
        val timeout = TdlibErrors.toGatewayError(TdlibTimeoutException("secret path /data/x"))
        assertEquals(ErrorCategory.TRANSIENT_SERVICE, timeout.category)
        assertFalse(timeout.safeDetail.orEmpty().contains("/data/x"))

        val transport = TdlibErrors.toGatewayError(TdlibTransportException(RuntimeException("token abc")))
        assertEquals(ErrorCategory.TRANSIENT_SERVICE, transport.category)
        assertFalse(transport.safeDetail.orEmpty().contains("abc"))
    }

    @Test
    fun `not found detection covers TDLib 404 responses`() {
        assertTrue(TdlibErrors.isNotFound(TdlibRequestException(404, "Not Found")))
        assertTrue(TdlibErrors.isNotFound(TdlibRequestException(400, "Message not found")))
        assertFalse(TdlibErrors.isNotFound(TdlibRequestException(500, "Internal")))
    }
}
