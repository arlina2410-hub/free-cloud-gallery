package com.fcg.core.telegramtdlib

import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.AuthUnavailableReason
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TdlibSessionTest {
    private val harness = TdlibTestHarness()

    @After
    fun tearDown() {
        harness.cleanup()
    }

    private fun session() = TdlibSession(
        harness.credentials,
        harness.storage,
        harness.secretStore,
        harness.factory,
    )

    @Test
    fun `ensureStarted configures TDLib with an encrypted app-private session`() = runBlocking {
        var authCalls = 0
        var capturedKey: ByteArray? = null
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> {
                    authCalls++
                    if (authCalls == 1) {
                        TdApi.AuthorizationStateWaitTdlibParameters()
                    } else {
                        TdApi.AuthorizationStateWaitPhoneNumber()
                    }
                }
                is TdApi.SetTdlibParameters -> {
                    capturedKey = function.databaseEncryptionKey.copyOf()
                    TdApi.Ok()
                }
                else -> TdApi.Ok()
            }
        }
        val session = session()
        try {
            session.ensureStarted()
            val parameters = harness.client.sent<TdApi.SetTdlibParameters>().single()
            assertEquals(123456, parameters.apiId)
            assertEquals("0123456789abcdef0123456789abcdef", parameters.apiHash)
            assertEquals(harness.storage.databaseDirectory.absolutePath, parameters.databaseDirectory)
            assertEquals(harness.storage.filesDirectory.absolutePath, parameters.filesDirectory)
            val key = requireNotNull(capturedKey)
            assertEquals(32, key.size)
            assertTrue(key.any { it.toInt() != 0 })
            assertTrue(parameters.useFileDatabase)
            assertTrue(parameters.useChatInfoDatabase)
            assertTrue(parameters.useMessageDatabase)
            assertFalse(parameters.useSecretChats)
            assertEquals("en", parameters.systemLanguageCode)
            assertTrue(harness.secretStore.hasSecret("tdlib_database_key_v1"))
            assertEquals(AuthFlowState.DISCONNECTED, session.status().state)
            session.markAuthorizationInProgress(true)
            assertEquals(AuthFlowState.WAITING_PHONE_NUMBER, session.status().state)
        } finally {
            session.shutdown()
        }
    }

    @Test
    fun `a stored database key is reused across restarts`() = runBlocking {
        val storedKey = ByteArray(32) { (it + 1).toByte() }
        harness.secretStore.putSecret("tdlib_database_key_v1", storedKey)
        var authCalls = 0
        var capturedKey: ByteArray? = null
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> {
                    authCalls++
                    if (authCalls == 1) TdApi.AuthorizationStateWaitTdlibParameters()
                    else TdApi.AuthorizationStateWaitPhoneNumber()
                }
                is TdApi.SetTdlibParameters -> {
                    capturedKey = function.databaseEncryptionKey.copyOf()
                    TdApi.Ok()
                }
                else -> TdApi.Ok()
            }
        }
        val session = session()
        try {
            session.ensureStarted()
            assertTrue(storedKey.contentEquals(capturedKey!!))
        } finally {
            session.shutdown()
        }
    }

    @Test
    fun `status before initialization reports structured not-initialized reason`() = runBlocking {
        val session = session()
        try {
            val status = session.status()
            assertEquals(AuthFlowState.UNAVAILABLE, status.state)
            assertEquals(AuthUnavailableReason.NOT_INITIALIZED, status.unavailableReason)
            assertEquals("The Telegram session is not initialized", status.safeDetail)
        } finally {
            session.shutdown()
        }
    }

    @Test
    fun `unsupported authorization challenge fails closed without leaking details`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateWaitOtherDeviceConfirmation(
                    "https://t.me/secret-confirmation-link",
                )
                else -> TdApi.Ok()
            }
        }
        val session = session()
        try {
            session.ensureStarted()
            val status = session.status()
            assertEquals(AuthFlowState.UNAVAILABLE, status.state)
            assertEquals(AuthUnavailableReason.QR_CONFIRMATION_REQUIRED, status.unavailableReason)
            assertFalse(status.safeDetail.orEmpty().contains("secret-confirmation-link"))
            assertFalse(status.safeDetail.orEmpty().contains("https://"))
        } finally {
            session.shutdown()
        }
    }

    @Test
    fun `listChatIds still reads GetChats after an immediate LoadChats not found`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateReady()
                is TdApi.GetMe -> TdlibTestData.user()
                is TdApi.LoadChats -> throw TdlibRequestException(404, "Not Found")
                is TdApi.GetChats -> TdApi.Chats(2, longArrayOf(100L, 101L))
                else -> TdApi.Ok()
            }
        }
        val session = session()
        try {
            session.ensureStarted()
            val ids = session.listChatIds()
            assertTrue(ids.containsAll(listOf(100L, 101L)))
            assertEquals(2, harness.client.sent<TdApi.LoadChats>().size)
            assertEquals(2, harness.client.sent<TdApi.GetChats>().size)
        } finally {
            session.shutdown()
        }
    }

    @Test
    fun `listChatIds treats 400 chat list not found as a non fatal exhausted list`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateReady()
                is TdApi.GetMe -> TdlibTestData.user()
                is TdApi.LoadChats -> throw TdlibRequestException(400, "Chat list not found")
                is TdApi.GetChats -> throw TdlibRequestException(400, "Chat list not found")
                else -> TdApi.Ok()
            }
        }
        val session = session()
        try {
            session.ensureStarted()
            val ids = session.listChatIds()
            assertTrue(ids.isEmpty())
            assertEquals(2, harness.client.sent<TdApi.LoadChats>().size)
            assertEquals(2, harness.client.sent<TdApi.GetChats>().size)
        } finally {
            session.shutdown()
        }
    }

    @Test
    fun `listChatIds isolates one failed list and preserves the other list`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateReady()
                is TdApi.GetMe -> TdlibTestData.user()
                is TdApi.LoadChats -> {
                    if (function.chatList is TdApi.ChatListMain) {
                        throw TdlibRequestException(500, "Internal")
                    }
                    throw TdlibRequestException(404, "Not Found")
                }
                is TdApi.GetChats -> {
                    if (function.chatList is TdApi.ChatListArchive) {
                        TdApi.Chats(1, longArrayOf(222L))
                    } else {
                        throw TdlibRequestException(500, "Internal")
                    }
                }
                else -> TdApi.Ok()
            }
        }
        val session = session()
        try {
            session.ensureStarted()
            val ids = session.listChatIds()
            assertTrue(ids.contains(222L))
            assertFalse(ids.contains(100L))
        } finally {
            session.shutdown()
        }
    }

    @Test
    fun `listChatIds propagates explicit session auth failure`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateReady()
                is TdApi.GetMe -> TdlibTestData.user()
                is TdApi.LoadChats -> throw TdlibRequestException(401, "AUTH_KEY_UNREGISTERED")
                else -> TdApi.Ok()
            }
        }
        val session = session()
        try {
            session.ensureStarted()
            val thrown = runCatching { session.listChatIds() }.exceptionOrNull()
            assertTrue(thrown is TdlibRequestException)
            assertEquals(401, (thrown as TdlibRequestException).code)
            assertEquals(1, harness.client.sent<TdApi.LoadChats>().size)
        } finally {
            session.shutdown()
        }
    }

    @Test
    fun `logout clears local session data and the database key`() = runBlocking {
        harness.storage.databaseDirectory.mkdirs()
        harness.storage.filesDirectory.mkdirs()
        File(harness.storage.databaseDirectory, "td.bin").writeText("session")
        var authCalls = 0
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> {
                    authCalls++
                    if (authCalls == 1) TdApi.AuthorizationStateWaitTdlibParameters()
                    else TdApi.AuthorizationStateReady()
                }
                is TdApi.GetMe -> TdlibTestData.user()
                is TdApi.LogOut -> {
                    harness.client.emit(
                        TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateWaitPhoneNumber()),
                    )
                    TdApi.Ok()
                }
                else -> TdApi.Ok()
            }
        }
        val result = harness.gateway.logout()
        assertTrue(result is com.fcg.core.telegramapi.GatewayResult.Success)
        assertEquals(
            AuthFlowState.DISCONNECTED,
            (result as com.fcg.core.telegramapi.GatewayResult.Success).value.state,
        )
        assertTrue(harness.client.closed)
        assertTrue(harness.client.destroyed)
        assertFalse(harness.storage.databaseDirectory.exists())
        assertFalse(harness.storage.filesDirectory.exists())
        assertFalse(harness.secretStore.hasSecret("tdlib_database_key_v1"))
    }

    @Test
    fun `cancelling an unfinished authorization removes only local session data`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateWaitPhoneNumber()
                else -> TdApi.Ok()
            }
        }
        val begin = harness.gateway.beginAuthorization()
        assertTrue(begin is com.fcg.core.telegramapi.GatewayResult.Success)
        assertEquals(
            AuthFlowState.WAITING_PHONE_NUMBER,
            (begin as com.fcg.core.telegramapi.GatewayResult.Success).value.state,
        )
        val cancelled = harness.gateway.cancelAuthorization()
        assertTrue(cancelled is com.fcg.core.telegramapi.GatewayResult.Success)
        assertEquals(
            AuthFlowState.CANCELLED,
            (cancelled as com.fcg.core.telegramapi.GatewayResult.Success).value.state,
        )
        assertFalse(harness.storage.databaseDirectory.exists())
        assertFalse(harness.secretStore.hasSecret("tdlib_database_key_v1"))
    }
}
