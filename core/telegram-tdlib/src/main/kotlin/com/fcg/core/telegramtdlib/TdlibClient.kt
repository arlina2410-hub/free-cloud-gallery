package com.fcg.core.telegramtdlib

import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Thin testable boundary around TDLib's global JNI client. Tests inject a fake implementation and
 * never touch [Client] or load the native `tdjni` library.
 */
internal interface TdlibClient {
    suspend fun request(function: TdApi.Function<*>): TdApi.Object
    suspend fun close()
    fun destroy()
}

internal fun interface TdlibClientFactory {
    fun create(onUpdate: (TdApi.Object) -> Unit): TdlibClient
}

internal object RealTdlibClientFactory : TdlibClientFactory {
    override fun create(onUpdate: (TdApi.Object) -> Unit): TdlibClient = RealTdlibClient(onUpdate)
}

/**
 * Real JNI-backed transport. This class is deliberately only constructed on a configured device
 * path; unit tests use [TdlibClientFactory] fakes so `tdjni` is never loaded in JVM tests.
 */
private class RealTdlibClient(
    private val onUpdate: (TdApi.Object) -> Unit,
) : TdlibClient {
    @Volatile
    private var client: Client? = null

    private fun ensureClient(): Client {
        client?.let { return it }
        synchronized(this) {
            client?.let { return it }
            try {
                // Keep TDLib's own logging out of Android logcat; FCG never logs raw TDLib output.
                Client.setLogMessageHandler(0, Client.LogMessageHandler { _, _ -> })
                try {
                    Client.execute(TdApi.SetLogStream(TdApi.LogStreamEmpty()))
                    Client.execute(TdApi.SetLogVerbosityLevel(0))
                } catch (_: Throwable) {
                    // Logging configuration is best-effort; it must never block client creation.
                }
                val created = Client.create(
                    Client.ResultHandler { update -> onUpdate(update) },
                    Client.ExceptionHandler { _ -> },
                    Client.ExceptionHandler { _ -> },
                )
                client = created
                return created
            } catch (e: Throwable) {
                throw TdlibUnavailableException("TDLib native client could not be created", e)
            }
        }
    }

    override suspend fun request(function: TdApi.Function<*>): TdApi.Object =
        suspendCancellableCoroutine { continuation ->
            val activeClient = try {
                ensureClient()
            } catch (e: Throwable) {
                continuation.resumeWithException(e)
                return@suspendCancellableCoroutine
            }
            try {
                activeClient.send(
                    function,
                    Client.ResultHandler { result ->
                        if (!continuation.isActive) return@ResultHandler
                        if (result is TdApi.Error) {
                            continuation.resumeWithException(TdlibRequestException(result.code, result.message))
                        } else {
                            continuation.resume(result)
                        }
                    },
                    Client.ExceptionHandler { error ->
                        if (continuation.isActive) {
                            continuation.resumeWithException(TdlibTransportException(error))
                        }
                    },
                )
            } catch (e: Throwable) {
                if (continuation.isActive) continuation.resumeWithException(TdlibTransportException(e))
            }
        }

    override suspend fun close() {
        val active = client ?: return
        try {
            active.send(TdApi.Close(), Client.ResultHandler { }, Client.ExceptionHandler { })
        } catch (_: Throwable) {
            // Closing is best-effort; the session key/database cleanup still runs.
        }
    }

    override fun destroy() {
        val active = client ?: return
        try {
            active.send(TdApi.Destroy(), Client.ResultHandler { }, Client.ExceptionHandler { })
        } catch (_: Throwable) {
            // The native client may already be closed.
        }
    }
}
