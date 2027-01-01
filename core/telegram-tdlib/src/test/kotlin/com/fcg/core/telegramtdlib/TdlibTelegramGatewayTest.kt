package com.fcg.core.telegramtdlib

import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationKind
import com.fcg.core.model.DestinationSelectionPolicy
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.RemoteReference
import com.fcg.core.model.Sha256
import com.fcg.core.security.AesGcmSecretStore
import com.fcg.core.security.InMemoryEncryptedBlobBackend
import com.fcg.core.security.SafeLogger
import com.fcg.core.security.SecretStoreException
import com.fcg.core.security.SecretStoreFailure
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.AuthUnavailableReason
import com.fcg.core.telegramapi.ContentStreamProvider
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.RemoteAvailabilityStatus
import com.fcg.core.telegramapi.RemoteUploadRequest
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.InvalidAlgorithmParameterException

class TdlibTelegramGatewayTest {
    private val harness = TdlibTestHarness()
    private val backend = TdlibReadyBackend()

    init {
        harness.factory.responder = backend::handle
    }

    @After
    fun tearDown() {
        harness.cleanup()
    }

    private fun <T> GatewayResult<T>.success(): T {
        assertTrue("expected success but was $this", this is GatewayResult.Success)
        return (this as GatewayResult.Success).value
    }

    private fun <T> GatewayResult<T>.failure(): com.fcg.core.telegramapi.GatewayError {
        assertTrue("expected failure but was $this", this is GatewayResult.Failure)
        return (this as GatewayResult.Failure).error
    }

    private fun textMessage(id: Long, text: String): TdApi.Message = TdApi.Message().apply {
        this.id = id
        chatId = TdlibTestData.SELF_CHAT_ID
        date = 1_700_000_000
        sendingState = TdApi.MessageSendingStatePending(0)
        content = TdApi.MessageText(TdApi.FormattedText(text, emptyArray()), null, null)
    }

    @Test
    fun `lists only Saved Messages and private channels`() = runBlocking {
        val destinations = harness.gateway.listDestinations().success()
        assertEquals(2, destinations.size)
        val saved = destinations.single { it.kind == DestinationKind.SAVED_MESSAGES }
        val channel = destinations.single { it.kind == DestinationKind.PRIVATE_CHANNEL }
        assertEquals(TdlibTestData.destinationId(TdlibTestData.SELF_CHAT_ID), saved.id)
        assertEquals(TdlibTestData.destinationId(TdlibTestData.CHANNEL_ID), channel.id)
        assertEquals("Private Backups", channel.displayName)
        assertTrue(saved.membershipConfirmed)
        assertTrue(saved.canPost)
        assertTrue(channel.membershipConfirmed)
        assertTrue(channel.canPost)
        assertTrue(channel.canReadHistory)
        assertEquals(2_000L * 1024L * 1024L, saved.capabilities.maxUploadBytes)
        assertEquals(2_000L * 1024L * 1024L, channel.capabilities.maxDownloadBytes)
        assertFalse(saved.capabilities.canVerifyRemoteSha256)
        assertTrue(destinations.none { it.remotePeerId == TdlibTestData.PUBLIC_CHANNEL_ID.toString() })
    }

    @Test
    fun `authenticated account with no private channels still lists Saved Messages`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateReady()
                is TdApi.GetMe -> TdlibTestData.user()
                is TdApi.CreatePrivateChat -> TdlibTestData.privateChat()
                is TdApi.LoadChats -> throw TdlibRequestException(404, "Not Found")
                is TdApi.GetChats -> throw TdlibRequestException(400, "Chat list not found")
                else -> TdApi.Ok()
            }
        }

        val destinations = harness.gateway.listDestinations().success()
        assertEquals(1, destinations.size)
        val saved = destinations.single()
        assertEquals(DestinationKind.SAVED_MESSAGES, saved.kind)
        assertEquals("Saved Messages", saved.displayName)
        assertEquals(TdlibTestData.destinationId(TdlibTestData.SELF_CHAT_ID), saved.id)
        assertEquals(TdlibTestData.SELF_CHAT_ID.toString(), saved.remotePeerId)
        assertTrue(saved.membershipConfirmed)
        assertTrue(saved.canPost)
        assertEquals(DestinationAvailability.AVAILABLE, saved.availability)
        assertEquals(2, harness.client.sent<TdApi.LoadChats>().size)
        assertEquals(2, harness.client.sent<TdApi.GetChats>().size)
        val create = harness.client.sent<TdApi.CreatePrivateChat>().single()
        assertEquals(TdlibTestData.ACCOUNT_ID, create.userId)
        assertTrue(create.force)
    }

    @Test
    fun `private channel lookup error is isolated from Saved Messages discovery`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateReady()
                is TdApi.GetMe -> TdlibTestData.user()
                is TdApi.CreatePrivateChat -> TdlibTestData.privateChat()
                is TdApi.LoadChats -> throw TdlibRequestException(404, "Not Found")
                is TdApi.GetChats -> TdApi.Chats(
                    2,
                    longArrayOf(TdlibTestData.SELF_CHAT_ID, TdlibTestData.CHANNEL_ID),
                )
                is TdApi.GetChat -> when (function.chatId) {
                    TdlibTestData.SELF_CHAT_ID -> TdlibTestData.privateChat()
                    TdlibTestData.CHANNEL_ID -> TdlibTestData.channelChat()
                    else -> throw TdlibRequestException(404, "Chat not found")
                }
                is TdApi.GetSupergroup -> TdlibTestData.privateSupergroup()
                is TdApi.GetChatMember -> throw TdlibRequestException(400, "USER_NOT_PARTICIPANT")
                else -> TdApi.Ok()
            }
        }

        val destinations = harness.gateway.listDestinations().success()
        assertEquals(1, destinations.size)
        assertEquals(DestinationKind.SAVED_MESSAGES, destinations.single().kind)
        assertTrue(harness.client.sent<TdApi.GetChatMember>().isNotEmpty())
    }

    @Test
    fun `Saved Messages discovery falls back to GetChat when forced creation fails`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateReady()
                is TdApi.GetMe -> TdlibTestData.user()
                is TdApi.CreatePrivateChat -> throw TdlibRequestException(400, "Chat not found")
                is TdApi.GetChat -> when (function.chatId) {
                    TdlibTestData.ACCOUNT_ID -> TdlibTestData.privateChat(
                        id = TdlibTestData.ACCOUNT_ID,
                        userId = TdlibTestData.ACCOUNT_ID,
                    )
                    else -> throw TdlibRequestException(404, "Chat not found")
                }
                is TdApi.LoadChats -> throw TdlibRequestException(404, "Not Found")
                is TdApi.GetChats -> throw TdlibRequestException(400, "Chat list not found")
                else -> TdApi.Ok()
            }
        }

        val destinations = harness.gateway.listDestinations().success()
        val saved = destinations.single()
        assertEquals(DestinationKind.SAVED_MESSAGES, saved.kind)
        assertEquals(TdlibTestData.destinationId(TdlibTestData.ACCOUNT_ID), saved.id)
        assertEquals(TdlibTestData.ACCOUNT_ID.toString(), saved.remotePeerId)
        val create = harness.client.sent<TdApi.CreatePrivateChat>().single()
        assertEquals(TdlibTestData.ACCOUNT_ID, create.userId)
        assertTrue(create.force)
        assertTrue(harness.client.sent<TdApi.GetChat>().any { it.chatId == TdlibTestData.ACCOUNT_ID })
    }

    @Test
    fun `Saved Messages discovery fails closed without a verified self chat`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateReady()
                is TdApi.GetMe -> TdlibTestData.user()
                is TdApi.CreatePrivateChat -> TdlibTestData.privateChat(
                    id = 555L,
                    userId = 999L,
                )
                is TdApi.GetChat -> throw TdlibRequestException(404, "Chat not found")
                else -> TdApi.Ok()
            }
        }

        val failure = harness.gateway.listDestinations().failure()
        assertEquals(ErrorCategory.TRANSIENT_SERVICE, failure.category)
        assertFalse(failure.safeDetail.orEmpty().contains("Chat not found"))
        assertTrue(harness.client.sent<TdApi.LoadChats>().isEmpty())
    }

    @Test
    fun `Saved Messages discovery propagates explicit session authorization failure`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateReady()
                is TdApi.GetMe -> TdlibTestData.user()
                is TdApi.CreatePrivateChat -> throw TdlibRequestException(401, "AUTH_KEY_UNREGISTERED")
                else -> TdApi.Ok()
            }
        }

        val failure = harness.gateway.listDestinations().failure()
        assertEquals(ErrorCategory.SESSION_EXPIRED, failure.category)
        assertTrue(harness.client.sent<TdApi.LoadChats>().isEmpty())
    }

    @Test
    fun `public channel is never offered or accepted as a destination`() = runBlocking {
        val publicId = TdlibTestData.destinationId(TdlibTestData.PUBLIC_CHANNEL_ID)
        val destinations = harness.gateway.listDestinations().success()
        assertTrue(destinations.none { it.id == publicId })
        assertTrue(destinations.none { it.remotePeerId == TdlibTestData.PUBLIC_CHANNEL_ID.toString() })

        assertEquals(
            ErrorCategory.DESTINATION_UNAVAILABLE,
            harness.gateway.verifyDestination(publicId).failure().category,
        )
        val bytes = "public-channel-attempt".toByteArray()
        val upload = harness.gateway.uploadOriginal(
            RemoteUploadRequest(
                destinationId = publicId,
                destinationPeerId = TdlibTestData.PUBLIC_CHANNEL_ID.toString(),
                clientToken = "fcg-public-channel-rejected",
                marker = TdlibTestData.marker(sha256 = Sha256.hex(bytes)),
                originalDisplayName = "photo.jpg",
                mimeType = "image/jpeg",
                sizeBytes = bytes.size.toLong(),
                sha256 = Sha256.hex(bytes),
                content = ContentStreamProvider { ByteArrayInputStream(bytes) },
            ),
        ).failure()
        assertEquals(ErrorCategory.DESTINATION_UNAVAILABLE, upload.category)
        assertTrue(harness.client.sent<TdApi.SendMessage>().isEmpty())
    }

    @Test
    fun `private channel without posting permission is reported ineligible`() = runBlocking {
        harness.factory.responder = { function ->
            if (function is TdApi.GetChatMember) {
                TdApi.ChatMember(
                    TdApi.MessageSenderUser(TdlibTestData.ACCOUNT_ID),
                    "",
                    0,
                    0,
                    TdApi.ChatMemberStatusMember(),
                )
            } else {
                backend.handle(function)
            }
        }
        val destinations = harness.gateway.listDestinations().success()
        val channel = destinations.single { it.kind == DestinationKind.PRIVATE_CHANNEL }
        assertTrue(channel.membershipConfirmed)
        assertFalse(channel.canPost)
        assertFalse(channel.capabilities.canUploadOriginal)
        assertEquals(DestinationAvailability.AVAILABLE, channel.availability)
        val validation = DestinationSelectionPolicy.validate(
            kind = channel.kind,
            membershipConfirmed = channel.membershipConfirmed,
            canPost = channel.canPost,
            canUploadOriginal = channel.capabilities.canUploadOriginal,
            availability = channel.availability,
        )
        assertFalse(validation.selectable)
        assertTrue(validation.reason.orEmpty().contains("Posting"))
    }

    @Test
    fun `destination diagnostics are stage-only and never expose identifiers or raw errors`() = runBlocking {
        val logs = mutableListOf<String>()
        val logger = SafeLogger({ _, _, message -> logs += message }, "FCG")
        val local = TdlibTestHarness(logger = logger)
        val accountId = 987654321L
        val selfChatId = 555666777L
        val channelChatId = -100123456789L
        val supergroupId = 123456L
        try {
            local.factory.responder = { function ->
                when (function) {
                    is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateReady()
                    is TdApi.GetMe -> TdlibTestData.user(accountId).apply {
                        firstName = "SensitiveFirst"
                        lastName = "SensitiveLast"
                    }
                    is TdApi.CreatePrivateChat -> TdlibTestData.privateChat(
                        id = selfChatId,
                        userId = accountId,
                    ).apply { title = "Sensitive Saved Title" }
                    is TdApi.LoadChats -> throw TdlibRequestException(
                        400,
                        "Chat list not found secret=TOPSECRET token=SYNTHETIC-TOKEN /data/user/0/com.fcg.app",
                    )
                    is TdApi.GetChats -> TdApi.Chats(
                        2,
                        longArrayOf(selfChatId, channelChatId),
                    )
                    is TdApi.GetChat -> TdlibTestData.channelChat(
                        id = channelChatId,
                        supergroupId = supergroupId,
                        title = "Sensitive Channel Title",
                    )
                    is TdApi.GetSupergroup -> TdlibTestData.privateSupergroup(id = supergroupId)
                    is TdApi.GetChatMember -> throw TdlibRequestException(
                        403,
                        "CHAT_ADMIN_REQUIRED Sensitive Channel Title phone=+15551234567",
                    )
                    else -> TdApi.Ok()
                }
            }

            val destinations = local.gateway.listDestinations().success()
            assertEquals(1, destinations.size)
            assertEquals(DestinationKind.SAVED_MESSAGES, destinations.single().kind)

            val text = logs.joinToString("\n")
            assertTrue(text.contains("stage=destinations_account outcome=ok"))
            assertTrue(text.contains("stage=destinations_saved_messages outcome=ok_force"))
            assertTrue(text.contains("stage=chat_list_main_load outcome=not_found"))
            assertTrue(
                text.contains(
                    "stage=destinations_channel_lookup outcome=skipped category=DESTINATION_UNAVAILABLE tdlib_code=403",
                ),
            )
            assertTrue(text.contains("stage=destinations_private_channels outcome=degraded"))
            assertTrue(text.contains("stage=destinations outcome=ok"))
            val forbidden = listOf(
                accountId.toString(),
                selfChatId.toString(),
                channelChatId.toString().removePrefix("-"),
                supergroupId.toString(),
                "Sensitive",
                "TOPSECRET",
                "SYNTHETIC-TOKEN",
                "CHAT_ADMIN_REQUIRED",
                "Chat list not found",
                "+15551234567",
                "/data/user/0",
                "0123456789abcdef0123456789abcdef",
            )
            for (value in forbidden) {
                assertFalse("diagnostics leaked '$value': $text", text.contains(value))
            }
        } finally {
            local.cleanup()
        }
    }

    @Test
    fun `premium account reports 4000 MiB per-file limit`() = runBlocking {
        harness.factory.responder = { function ->
            if (function is TdApi.GetMe) {
                TdlibTestData.user().apply { isPremium = true }
            } else {
                backend.handle(function)
            }
        }
        val destinations = harness.gateway.listDestinations().success()
        val saved = destinations.single { it.kind == DestinationKind.SAVED_MESSAGES }
        assertEquals(4_000L * 1024L * 1024L, saved.capabilities.maxUploadBytes)
        assertEquals(4_000L * 1024L * 1024L, saved.capabilities.maxDownloadBytes)
    }

    @Test
    fun `verifyDestination returns the same stable identity or fails closed`() = runBlocking {
        val saved = harness.gateway.listDestinations().success()
            .single { it.kind == DestinationKind.SAVED_MESSAGES }
        val verified = harness.gateway.verifyDestination(saved.id).success()
        assertEquals(saved.id, verified.id)
        assertEquals(saved.remotePeerId, verified.remotePeerId)

        val missing = harness.gateway.verifyDestination(
            com.fcg.core.model.DestinationId("dst_unknown"),
        ).failure()
        assertEquals(ErrorCategory.DESTINATION_UNAVAILABLE, missing.category)
    }

    @Test
    fun `uploads the original bytes as a document and confirms only after remote success`() = runBlocking {
        val bytes = "hello".toByteArray()
        val sha = Sha256.hex(bytes)
        val marker = TdlibTestData.marker(sha256 = sha)
        val token = "fcg-upload-test-token"
        val destination = harness.gateway.listDestinations().success()
            .single { it.kind == DestinationKind.SAVED_MESSAGES }

        harness.factory.responder = { function ->
            if (function is TdApi.SendMessage) {
                val content = function.inputMessageContent as TdApi.InputMessageDocument
                val caption = content.caption.text
                val temporary = TdlibTestData.documentMessage(
                    111,
                    TdlibTestData.SELF_CHAT_ID,
                    caption,
                    sizeBytes = bytes.size.toLong(),
                )
                val confirmed = TdlibTestData.documentMessage(
                    222,
                    TdlibTestData.SELF_CHAT_ID,
                    caption,
                    sizeBytes = bytes.size.toLong(),
                )
                harness.client.emit(TdApi.UpdateMessageSendSucceeded(confirmed, 111))
                temporary
            } else {
                backend.handle(function)
            }
        }

        val request = RemoteUploadRequest(
            destinationId = destination.id,
            destinationPeerId = destination.remotePeerId,
            clientToken = token,
            marker = marker,
            originalDisplayName = "photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = bytes.size.toLong(),
            sha256 = sha,
            content = ContentStreamProvider { ByteArrayInputStream(bytes) },
        )
        val progress = mutableListOf<Long>()
        val receipt = harness.gateway.uploadOriginal(request) { progress += it }.success()
        assertEquals("222", receipt.reference.remoteMessageId)
        assertEquals(destination.remotePeerId, receipt.reference.remotePeerId)
        assertEquals(destination.id, receipt.reference.destinationId)
        assertEquals(bytes.size.toLong(), receipt.reference.remoteFileSizeBytes)
        assertEquals(marker, receipt.storedMarker)
        assertEquals(bytes.size.toLong(), receipt.remoteMetadata?.sizeBytes)
        assertEquals(bytes.size.toLong(), progress.last())

        val sent = harness.client.sent<TdApi.SendMessage>().single()
        val caption = (sent.inputMessageContent as TdApi.InputMessageDocument).caption.text
        assertTrue(caption.startsWith(marker))
        assertTrue(TdlibCaption.containsExactToken(caption, token))
        assertTrue(harness.storage.stagingDirectory.listFiles().isNullOrEmpty())
    }

    @Test
    fun `rate-limited send is reported as retryable and never confirmed`() = runBlocking {
        val bytes = "hello".toByteArray()
        val sha = Sha256.hex(bytes)
        val marker = TdlibTestData.marker(sha256 = sha)
        val destination = harness.gateway.listDestinations().success()
            .single { it.kind == DestinationKind.SAVED_MESSAGES }

        harness.factory.responder = { function ->
            if (function is TdApi.SendMessage) {
                val caption = (function.inputMessageContent as TdApi.InputMessageDocument).caption.text
                val temporary = TdlibTestData.documentMessage(
                    111,
                    TdlibTestData.SELF_CHAT_ID,
                    caption,
                    sizeBytes = bytes.size.toLong(),
                )
                val error = TdApi.Error(429, "FLOOD_WAIT_30")
                val failed = TdlibTestData.documentMessage(
                    111,
                    TdlibTestData.SELF_CHAT_ID,
                    caption,
                    sizeBytes = bytes.size.toLong(),
                ).apply {
                    sendingState = TdApi.MessageSendingStateFailed(error, true, false, false, false, 0, 30.0)
                }
                harness.client.emit(TdApi.UpdateMessageSendFailed(failed, 111, error))
                temporary
            } else {
                backend.handle(function)
            }
        }

        val failure = harness.gateway.uploadOriginal(
            RemoteUploadRequest(
                destination.id,
                destination.remotePeerId,
                "fcg-upload-rate-limited",
                marker,
                "photo.jpg",
                "image/jpeg",
                bytes.size.toLong(),
                sha,
                ContentStreamProvider { ByteArrayInputStream(bytes) },
            ),
        ).failure()
        assertEquals(ErrorCategory.REMOTE_RATE_LIMIT, failure.category)
        assertEquals(30L, failure.retryAfterSeconds)
        assertTrue(harness.storage.stagingDirectory.listFiles().isNullOrEmpty())
    }

    @Test
    fun `a remote size mismatch is an integrity failure`() = runBlocking {
        val bytes = "hello".toByteArray()
        val sha = Sha256.hex(bytes)
        val marker = TdlibTestData.marker(sha256 = sha)
        val destination = harness.gateway.listDestinations().success()
            .single { it.kind == DestinationKind.SAVED_MESSAGES }

        harness.factory.responder = { function ->
            if (function is TdApi.SendMessage) {
                val caption = (function.inputMessageContent as TdApi.InputMessageDocument).caption.text
                val temporary = TdlibTestData.documentMessage(111, TdlibTestData.SELF_CHAT_ID, caption)
                val confirmed = TdlibTestData.documentMessage(
                    222,
                    TdlibTestData.SELF_CHAT_ID,
                    caption,
                    sizeBytes = bytes.size.toLong() - 1,
                )
                harness.client.emit(TdApi.UpdateMessageSendSucceeded(confirmed, 111))
                temporary
            } else {
                backend.handle(function)
            }
        }

        val failure = harness.gateway.uploadOriginal(
            RemoteUploadRequest(
                destination.id,
                destination.remotePeerId,
                "fcg-upload-size-mismatch",
                marker,
                "photo.jpg",
                "image/jpeg",
                bytes.size.toLong(),
                sha,
                ContentStreamProvider { ByteArrayInputStream(bytes) },
            ),
        ).failure()
        assertEquals(ErrorCategory.INTEGRITY_MISMATCH, failure.category)
    }

    @Test
    fun `reconciliation finds only the exact client token`() = runBlocking {
        val marker = TdlibTestData.marker()
        val token = "fcg-upload-reconcile-token"
        val caption = requireNotNull(TdlibCaption.build(marker, token))
        backend.searchMessages = arrayOf(
            TdlibTestData.documentMessage(300, TdlibTestData.SELF_CHAT_ID, caption),
        )
        val destination = harness.gateway.listDestinations().success()
            .single { it.kind == DestinationKind.SAVED_MESSAGES }

        val found = harness.gateway.findByClientToken(
            destination.id,
            destination.remotePeerId,
            token,
        ).success()
        assertNotNull(found)
        assertEquals("300", found!!.reference.remoteMessageId)
        assertEquals(marker, found.storedMarker)

        val notFound = harness.gateway.findByClientToken(
            destination.id,
            destination.remotePeerId,
            "fcg-upload-different-token",
        ).success()
        assertNull(notFound)
    }

    @Test
    fun `reconciliation falls back to exact bounded history scan when search misses`() = runBlocking {
        val marker = TdlibTestData.marker()
        val token = "fcg-upload-history-fallback-token"
        val caption = requireNotNull(TdlibCaption.build(marker, token))
        backend.searchMessages = emptyArray()
        backend.history = arrayOf(
            TdlibTestData.documentMessage(301, TdlibTestData.SELF_CHAT_ID, caption),
        )
        val destination = harness.gateway.listDestinations().success()
            .single { it.kind == DestinationKind.SAVED_MESSAGES }

        val found = harness.gateway.findByClientToken(
            destination.id,
            destination.remotePeerId,
            token,
        ).success()
        assertNotNull(found)
        assertEquals("301", found!!.reference.remoteMessageId)
        assertTrue(harness.client.sent<TdApi.GetChatHistory>().isNotEmpty())
    }

    @Test
    fun `reconciliation scans bounded Saved Messages topics when root history is empty`() = runBlocking {
        val marker = TdlibTestData.marker()
        val token = "fcg-upload-topic-fallback-token"
        val caption = requireNotNull(TdlibCaption.build(marker, token))
        val topicChat = TdlibTestData.privateChat().apply { viewAsTopics = true }
        val topicMessage = TdlibTestData.documentMessage(302, TdlibTestData.SELF_CHAT_ID, caption)
        var emittedTopic = false
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.CreatePrivateChat -> topicChat
                is TdApi.GetChat -> topicChat
                is TdApi.SearchChatMessages -> TdApi.FoundChatMessages(0, emptyArray(), 0)
                is TdApi.GetChatHistory -> TdApi.Messages(0, emptyArray())
                is TdApi.LoadSavedMessagesTopics -> {
                    if (!emittedTopic) {
                        emittedTopic = true
                        harness.client.emit(
                            TdApi.UpdateSavedMessagesTopic(
                                TdApi.SavedMessagesTopic(
                                    9001L,
                                    TdApi.SavedMessagesTopicTypeMyNotes(),
                                    false,
                                    5L,
                                    null,
                                    null,
                                ),
                            ),
                        )
                    }
                    TdApi.Ok()
                }
                is TdApi.GetSavedMessagesTopicHistory -> TdApi.Messages(1, arrayOf(topicMessage))
                else -> backend.handle(function)
            }
        }
        val destination = harness.gateway.listDestinations().success()
            .single { it.kind == DestinationKind.SAVED_MESSAGES }

        val found = harness.gateway.findByClientToken(
            destination.id,
            destination.remotePeerId,
            token,
        ).success()
        assertNotNull(found)
        assertEquals("302", found!!.reference.remoteMessageId)
        assertTrue(harness.client.sent<TdApi.GetSavedMessagesTopicHistory>().isNotEmpty())
    }

    @Test
    fun `private channels with null usernames object in TDLib are discovered`() = runBlocking {
        harness.factory.responder = { function ->
            if (function is TdApi.GetSupergroup &&
                function.supergroupId == TdlibTestData.CHANNEL_SUPERGROUP_ID
            ) {
                TdlibTestData.privateSupergroup().apply { usernames = null }
            } else {
                backend.handle(function)
            }
        }
        val destinations = harness.gateway.listDestinations().success()
        assertEquals(2, destinations.size)
        assertTrue(destinations.any { it.kind == DestinationKind.PRIVATE_CHANNEL })
    }

    @Test
    fun `downloads the remote original and reports its real hash`() = runBlocking {
        val bytes = "hello".toByteArray()
        val filesDirectory = harness.storage.filesDirectory.apply { mkdirs() }
        val local = File(filesDirectory, "downloaded.bin").apply { writeBytes(bytes) }
        val message = TdlibTestData.documentMessage(
            400,
            TdlibTestData.SELF_CHAT_ID,
            TdlibTestData.marker(),
            localPath = local.absolutePath,
        )
        backend.messages[400] = message
        backend.files[55] = (message.content as TdApi.MessageDocument).document.document

        val reference = RemoteReference(
            destinationId = TdlibTestData.destinationId(TdlibTestData.SELF_CHAT_ID),
            remotePeerId = TdlibTestData.SELF_CHAT_ID.toString(),
            remoteMessageId = "400",
            remoteFileReference = "55",
            remoteFileSizeBytes = bytes.size.toLong(),
        )
        val sink = ByteArrayOutputStream()
        val receipt = harness.gateway.downloadOriginal(reference, sink).success()
        assertEquals(bytes.size.toLong(), receipt.bytesWritten)
        assertEquals(Sha256.hex(bytes), receipt.sha256)
        assertTrue(bytes.contentEquals(sink.toByteArray()))

        val missing = harness.gateway.downloadOriginal(
            reference.copy(remoteMessageId = "999"),
            ByteArrayOutputStream(),
        ).failure()
        assertEquals(ErrorCategory.REMOTE_UNAVAILABLE, missing.category)
    }

    @Test
    fun `download rejects a changed remote file identifier before fetching bytes`() = runBlocking {
        val bytes = "hello".toByteArray()
        val filesDirectory = harness.storage.filesDirectory.apply { mkdirs() }
        val local = File(filesDirectory, "changed.bin").apply { writeBytes(bytes) }
        val message = TdlibTestData.documentMessage(
            402,
            TdlibTestData.SELF_CHAT_ID,
            TdlibTestData.marker(),
            fileId = 55,
            localPath = local.absolutePath,
        )
        backend.messages[402] = message
        backend.files[55] = (message.content as TdApi.MessageDocument).document.document

        val reference = RemoteReference(
            destinationId = TdlibTestData.destinationId(TdlibTestData.SELF_CHAT_ID),
            remotePeerId = TdlibTestData.SELF_CHAT_ID.toString(),
            remoteMessageId = "402",
            remoteFileReference = "56",
            remoteFileSizeBytes = bytes.size.toLong(),
        )
        val sink = ByteArrayOutputStream()
        val failure = harness.gateway.downloadOriginal(reference, sink).failure()
        assertEquals(ErrorCategory.INTEGRITY_MISMATCH, failure.category)
        assertTrue(sink.size() == 0)
        assertTrue(harness.client.sent<TdApi.DownloadFile>().isEmpty())
    }

    @Test
    fun `download rejects missing or blank stored file references`() = runBlocking {
        val bytes = "hello".toByteArray()
        val filesDirectory = harness.storage.filesDirectory.apply { mkdirs() }
        val local = File(filesDirectory, "missing-ref.bin").apply { writeBytes(bytes) }
        val message = TdlibTestData.documentMessage(
            403,
            TdlibTestData.SELF_CHAT_ID,
            TdlibTestData.marker(),
            localPath = local.absolutePath,
        )
        backend.messages[403] = message
        backend.files[55] = (message.content as TdApi.MessageDocument).document.document

        for (storedReference in listOf(null, "", "   ")) {
            val reference = RemoteReference(
                destinationId = TdlibTestData.destinationId(TdlibTestData.SELF_CHAT_ID),
                remotePeerId = TdlibTestData.SELF_CHAT_ID.toString(),
                remoteMessageId = "403",
                remoteFileReference = storedReference,
                remoteFileSizeBytes = bytes.size.toLong(),
            )
            val failure = harness.gateway.downloadOriginal(reference, ByteArrayOutputStream()).failure()
            assertEquals(ErrorCategory.INTEGRITY_MISMATCH, failure.category)
        }
        assertTrue(harness.client.sent<TdApi.DownloadFile>().isEmpty())
    }

    @Test
    fun `download rejects a non-positive remote file identifier`() = runBlocking {
        val bytes = "hello".toByteArray()
        val filesDirectory = harness.storage.filesDirectory.apply { mkdirs() }
        val local = File(filesDirectory, "zero-id.bin").apply { writeBytes(bytes) }
        val message = TdlibTestData.documentMessage(
            404,
            TdlibTestData.SELF_CHAT_ID,
            TdlibTestData.marker(),
            fileId = 0,
            localPath = local.absolutePath,
        )
        backend.messages[404] = message

        val reference = RemoteReference(
            destinationId = TdlibTestData.destinationId(TdlibTestData.SELF_CHAT_ID),
            remotePeerId = TdlibTestData.SELF_CHAT_ID.toString(),
            remoteMessageId = "404",
            remoteFileReference = "0",
            remoteFileSizeBytes = bytes.size.toLong(),
        )
        val failure = harness.gateway.downloadOriginal(reference, ByteArrayOutputStream()).failure()
        assertEquals(ErrorCategory.INTEGRITY_MISMATCH, failure.category)
        assertTrue(harness.client.sent<TdApi.DownloadFile>().isEmpty())
    }

    @Test
    fun `download rejects stored or reported size mismatches including zero metadata`() = runBlocking {
        val bytes = "hello".toByteArray()
        val filesDirectory = harness.storage.filesDirectory.apply { mkdirs() }
        val local = File(filesDirectory, "size-mismatch.bin").apply { writeBytes(bytes) }
        val message = TdlibTestData.documentMessage(
            405,
            TdlibTestData.SELF_CHAT_ID,
            TdlibTestData.marker(),
            sizeBytes = bytes.size.toLong(),
            localPath = local.absolutePath,
        )
        backend.messages[405] = message
        backend.files[55] = (message.content as TdApi.MessageDocument).document.document

        val base = RemoteReference(
            destinationId = TdlibTestData.destinationId(TdlibTestData.SELF_CHAT_ID),
            remotePeerId = TdlibTestData.SELF_CHAT_ID.toString(),
            remoteMessageId = "405",
            remoteFileReference = "55",
            remoteFileSizeBytes = bytes.size.toLong(),
        )
        val wrongExpected = harness.gateway.downloadOriginal(
            base.copy(remoteFileSizeBytes = bytes.size.toLong() + 1L),
            ByteArrayOutputStream(),
        ).failure()
        assertEquals(ErrorCategory.INTEGRITY_MISMATCH, wrongExpected.category)

        val zeroFileBytes = "hello".toByteArray()
        val zeroFileMessage = TdlibTestData.documentMessage(
            406,
            TdlibTestData.SELF_CHAT_ID,
            TdlibTestData.marker(),
            sizeBytes = 0,
            localPath = File(filesDirectory, "zero-size.bin").apply { writeBytes(zeroFileBytes) }.absolutePath,
        )
        backend.messages[406] = zeroFileMessage
        backend.files[55] = (zeroFileMessage.content as TdApi.MessageDocument).document.document
        val zeroMetadata = harness.gateway.downloadOriginal(
            base.copy(remoteMessageId = "406", remoteFileSizeBytes = zeroFileBytes.size.toLong()),
            ByteArrayOutputStream(),
        ).failure()
        assertEquals(ErrorCategory.INTEGRITY_MISMATCH, zeroMetadata.category)
        assertTrue(harness.client.sent<TdApi.DownloadFile>().isEmpty())
    }

    @Test
    fun `downloads outside FCG session storage are rejected as an integrity failure`() = runBlocking {
        val bytes = "hello".toByteArray()
        val outside = File(harness.tempRoot, "outside.bin").apply { writeBytes(bytes) }
        val message = TdlibTestData.documentMessage(
            401,
            TdlibTestData.SELF_CHAT_ID,
            TdlibTestData.marker(),
            localPath = outside.absolutePath,
        )
        backend.messages[401] = message
        backend.files[55] = (message.content as TdApi.MessageDocument).document.document

        val reference = RemoteReference(
            destinationId = TdlibTestData.destinationId(TdlibTestData.SELF_CHAT_ID),
            remotePeerId = TdlibTestData.SELF_CHAT_ID.toString(),
            remoteMessageId = "401",
            remoteFileReference = "55",
            remoteFileSizeBytes = bytes.size.toLong(),
        )
        val failure = harness.gateway.downloadOriginal(reference, ByteArrayOutputStream()).failure()
        assertEquals(ErrorCategory.INTEGRITY_MISMATCH, failure.category)
    }

    @Test
    fun `enumerates marked remote items with a bounded cursor`() = runBlocking {
        val marker = TdlibTestData.marker()
        backend.history = arrayOf(
            TdlibTestData.documentMessage(500, TdlibTestData.SELF_CHAT_ID, marker),
            TdlibTestData.documentMessage(499, TdlibTestData.SELF_CHAT_ID, "not an FCG item"),
        )
        val destination = harness.gateway.listDestinations().success()
            .single { it.kind == DestinationKind.SAVED_MESSAGES }

        val first = harness.gateway.enumerateDestination(destination.id).success()
        assertEquals(1, first.items.size)
        assertEquals(destination.id, first.items.single().reference.destinationId)
        assertEquals(marker, first.items.single().marker)
        assertEquals(5L, first.items.single().sizeBytes)
        assertNotNull(first.nextPageToken)

        backend.history = emptyArray()
        val second = harness.gateway.enumerateDestination(destination.id, first.nextPageToken).success()
        assertTrue(second.items.isEmpty())
        assertNull(second.nextPageToken)

        val invalid = harness.gateway.enumerateDestination(destination.id, "v1|bad").failure()
        assertEquals(ErrorCategory.UNKNOWN_REDACTED, invalid.category)
    }

    @Test
    fun `enumerates only valid marked documents and ignores text or missing-file markers`() = runBlocking {
        val marker = TdlibTestData.marker()
        val captionWithToken = "$marker\nFCG-TOKEN=non-secret-test-token"
        backend.history = arrayOf(
            TdlibTestData.documentMessage(700, TdlibTestData.SELF_CHAT_ID, marker, fileId = 88),
            textMessage(701, marker),
            textMessage(702, captionWithToken),
            TdlibTestData.documentMessage(703, TdlibTestData.SELF_CHAT_ID, marker, fileId = 0),
            TdlibTestData.documentMessage(704, TdlibTestData.SELF_CHAT_ID, null, fileId = 90),
            TdlibTestData.documentMessage(705, TdlibTestData.SELF_CHAT_ID, "malformed marker", fileId = 91),
            TdlibTestData.documentMessage(706, TdlibTestData.SELF_CHAT_ID, captionWithToken, fileId = 89),
        )
        val destination = harness.gateway.listDestinations().success()
            .single { it.kind == DestinationKind.SAVED_MESSAGES }

        val page = harness.gateway.enumerateDestination(destination.id).success()
        assertEquals(listOf("700", "706"), page.items.map { it.reference.remoteMessageId })
        assertEquals(listOf("88", "89"), page.items.map { it.reference.remoteFileReference })
        assertTrue(page.items.all { it.remoteAvailable })
        assertTrue(page.items.none { it.reference.remoteFileReference.isNullOrBlank() })
        assertTrue(page.items.all { it.marker == marker })
        assertTrue(page.items.all { it.sizeBytes == 5L })
    }

    @Test
    fun `deletes remote copies with Saved Messages and channel semantics`() = runBlocking {
        val savedReference = RemoteReference(
            TdlibTestData.destinationId(TdlibTestData.SELF_CHAT_ID),
            TdlibTestData.SELF_CHAT_ID.toString(),
            "500",
        )
        assertTrue(harness.gateway.deleteRemote(savedReference) is GatewayResult.Success)
        assertEquals(false, backend.deletedRevoke)
        assertEquals(listOf(500L), backend.deletedMessageIds)

        val channelReference = RemoteReference(
            TdlibTestData.destinationId(TdlibTestData.CHANNEL_ID),
            TdlibTestData.CHANNEL_ID.toString(),
            "501",
        )
        assertTrue(harness.gateway.deleteRemote(channelReference) is GatewayResult.Success)
        assertEquals(true, backend.deletedRevoke)
        assertEquals(listOf(501L), backend.deletedMessageIds)
    }

    @Test
    fun `availability reports missing and available remote messages honestly`() = runBlocking {
        val reference = RemoteReference(
            TdlibTestData.destinationId(TdlibTestData.SELF_CHAT_ID),
            TdlibTestData.SELF_CHAT_ID.toString(),
            "600",
        )
        assertEquals(
            RemoteAvailabilityStatus.MISSING,
            harness.gateway.checkRemoteAvailability(reference).success(),
        )
        backend.messages[600] = TdlibTestData.documentMessage(600, TdlibTestData.SELF_CHAT_ID, null)
        assertEquals(
            RemoteAvailabilityStatus.AVAILABLE,
            harness.gateway.checkRemoteAvailability(reference).success(),
        )
    }

    @Test
    fun `authorization flow maps phone code and password states`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateWaitPhoneNumber()
                is TdApi.SetAuthenticationPhoneNumber -> {
                    harness.client.emit(
                        TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateWaitCode()),
                    )
                    TdApi.Ok()
                }
                is TdApi.CheckAuthenticationCode -> {
                    harness.client.emit(
                        TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateReady()),
                    )
                    TdApi.Ok()
                }
                is TdApi.GetMe -> TdlibTestData.user()
                else -> TdApi.Ok()
            }
        }
        val begun = harness.gateway.beginAuthorization().success()
        assertEquals(AuthFlowState.WAITING_PHONE_NUMBER, begun.state)
        val code = harness.gateway.submitPhoneNumber("+15551234567").success()
        assertEquals(AuthFlowState.WAITING_CODE, code.state)
        val connected = harness.gateway.submitVerificationCode("12345").success()
        assertEquals(AuthFlowState.CONNECTED, connected.state)
    }

    @Test
    fun `password step is mapped without exposing the password`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateWaitPassword()
                is TdApi.CheckAuthenticationPassword -> {
                    harness.client.emit(
                        TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateReady()),
                    )
                    TdApi.Ok()
                }
                is TdApi.GetMe -> TdlibTestData.user()
                else -> TdApi.Ok()
            }
        }
        val status = harness.gateway.beginAuthorization().success()
        assertEquals(AuthFlowState.WAITING_PASSWORD, status.state)
        val connected = harness.gateway.submitPassword("correct horse battery staple").success()
        assertEquals(AuthFlowState.CONNECTED, connected.state)
        assertFalse(connected.safeDetail.orEmpty().contains("correct horse"))
    }

    @Test
    fun `invalid phone input is rejected before any Telegram request`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateWaitPhoneNumber()
                else -> TdApi.Ok()
            }
        }
        harness.gateway.beginAuthorization().success()
        val failure = harness.gateway.submitPhoneNumber("not a phone\nnumber").failure()
        assertEquals(ErrorCategory.AUTH_REQUIRED, failure.category)
        assertTrue(harness.client.sent<TdApi.SetAuthenticationPhoneNumber>().isEmpty())
    }

    @Test
    fun `email address and email code authorization steps complete cleanly without leaking inputs`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateWaitPhoneNumber()
                is TdApi.SetAuthenticationPhoneNumber -> {
                    harness.client.emit(
                        TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateWaitEmailAddress()),
                    )
                    TdApi.Ok()
                }
                is TdApi.SetAuthenticationEmailAddress -> {
                    harness.client.emit(
                        TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateWaitEmailCode()),
                    )
                    TdApi.Ok()
                }
                is TdApi.CheckAuthenticationEmailCode -> {
                    harness.client.emit(
                        TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateWaitCode()),
                    )
                    TdApi.Ok()
                }
                is TdApi.CheckAuthenticationCode -> {
                    harness.client.emit(
                        TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateReady()),
                    )
                    TdApi.Ok()
                }
                is TdApi.GetMe -> TdlibTestData.user()
                else -> TdApi.Ok()
            }
        }
        assertEquals(AuthFlowState.WAITING_PHONE_NUMBER, harness.gateway.beginAuthorization().success().state)
        val emailStep = harness.gateway.submitPhoneNumber("+15551234567").success()
        assertEquals(AuthFlowState.WAITING_EMAIL_ADDRESS, emailStep.state)
        val emailCodeStep = harness.gateway.submitEmailAddress("user@example.com").success()
        assertEquals(AuthFlowState.WAITING_EMAIL_CODE, emailCodeStep.state)
        assertFalse(emailCodeStep.safeDetail.orEmpty().contains("user@example.com"))
        val smsCodeStep = harness.gateway.submitEmailCode("654321").success()
        assertEquals(AuthFlowState.WAITING_CODE, smsCodeStep.state)
        assertFalse(smsCodeStep.safeDetail.orEmpty().contains("654321"))
        val connected = harness.gateway.submitVerificationCode("12345").success()
        assertEquals(AuthFlowState.CONNECTED, connected.state)
    }

    @Test
    fun `invalid email address is rejected before any Telegram request`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateWaitEmailAddress()
                else -> TdApi.Ok()
            }
        }
        harness.gateway.beginAuthorization().success()
        val failure = harness.gateway.submitEmailAddress("not-an-email").failure()
        assertEquals(ErrorCategory.AUTH_REQUIRED, failure.category)
        assertTrue(harness.client.sent<TdApi.SetAuthenticationEmailAddress>().isEmpty())
    }

    @Test
    fun `wait registration maps to UNAVAILABLE with explicit non-signup message`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateWaitRegistration()
                else -> TdApi.Ok()
            }
        }
        val status = harness.gateway.authStatus().success()
        assertEquals(AuthFlowState.UNAVAILABLE, status.state)
        assertEquals(AuthUnavailableReason.ACCOUNT_NOT_REGISTERED, status.unavailableReason)
        assertTrue(status.safeDetail.orEmpty().contains("does not create new Telegram accounts"))
    }

    @Test
    fun `wait other device confirmation maps to UNAVAILABLE with QR guidance`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateWaitOtherDeviceConfirmation("tg://login?token=fake")
                else -> TdApi.Ok()
            }
        }
        val status = harness.gateway.authStatus().success()
        assertEquals(AuthFlowState.UNAVAILABLE, status.state)
        assertEquals(AuthUnavailableReason.QR_CONFIRMATION_REQUIRED, status.unavailableReason)
        assertTrue(status.safeDetail.orEmpty().contains("QR confirmation"))
        assertFalse(status.safeDetail.orEmpty().contains("tg://login"))
    }

    @Test
    fun `wait premium purchase maps to UNAVAILABLE without requiring premium`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateWaitPremiumPurchase()
                else -> TdApi.Ok()
            }
        }
        val status = harness.gateway.authStatus().success()
        assertEquals(AuthFlowState.UNAVAILABLE, status.state)
        assertEquals(AuthUnavailableReason.PREMIUM_PURCHASE_REQUIRED, status.unavailableReason)
        assertTrue(status.safeDetail.orEmpty().contains("Premium"))
    }

    @Test
    fun `beginAuthorization prepares TDLib for phone number auth without sending a phone request`() = runBlocking {
        harness.factory.responder = { function ->
            when (function) {
                is TdApi.GetAuthorizationState -> {
                    if (harness.client.sent<TdApi.SetTdlibParameters>().isEmpty()) {
                        TdApi.AuthorizationStateWaitTdlibParameters()
                    } else {
                        TdApi.AuthorizationStateWaitPhoneNumber()
                    }
                }
                else -> TdApi.Ok()
            }
        }
        val status = harness.gateway.beginAuthorization().success()
        assertEquals(AuthFlowState.WAITING_PHONE_NUMBER, status.state)
        assertTrue(harness.secretStore.hasSecret("tdlib_database_key_v1"))
        val parameters = harness.client.sent<TdApi.SetTdlibParameters>().single()
        assertEquals(32, parameters.databaseEncryptionKey.size)
        assertEquals(harness.storage.databaseDirectory.absolutePath, parameters.databaseDirectory)
        assertTrue(harness.client.sent<TdApi.SetAuthenticationPhoneNumber>().isEmpty())
        assertEquals(2, harness.client.sent<TdApi.GetAuthorizationState>().size)
    }

    @Test
    fun `secure storage setup failure blocks TDLib configuration with redacted diagnostic`() = runBlocking {
        val failingStore = AesGcmSecretStore(
            keyProvider = {
                throw SecretStoreException(
                    SecretStoreFailure.ENCRYPTION_FAILED,
                    "Secret encryption failed",
                    InvalidAlgorithmParameterException(
                        "Caller-provided IV not permitted; token=synthetic-token at /data/user/0/com.fcg.app/files/secure",
                    ),
                )
            },
            backend = InMemoryEncryptedBlobBackend(),
        )
        val gateway = TdlibTelegramGateway(
            harness.credentials,
            harness.storage,
            failingStore,
            harness.factory,
        )
        try {
            harness.factory.responder = { function ->
                when (function) {
                    is TdApi.GetAuthorizationState -> TdApi.AuthorizationStateWaitTdlibParameters()
                    else -> TdApi.Ok()
                }
            }
            val failure = gateway.beginAuthorization().failure()
            assertEquals(ErrorCategory.AUTH_REQUIRED, failure.category)
            val detail = failure.safeDetail.orEmpty()
            assertTrue(detail.contains("Secure Telegram session storage is unavailable"))
            assertTrue(detail.contains("Secure Telegram session key could not be stored"))
            assertTrue(detail.contains("Secret encryption failed"))
            assertTrue(detail.contains("InvalidAlgorithmParameterException"))
            assertFalse(detail.contains("synthetic-token"))
            assertFalse(detail.contains("/data/user/0"))
            assertTrue(harness.client.sent<TdApi.SetTdlibParameters>().isEmpty())
        } finally {
            gateway.close()
        }
    }
}
