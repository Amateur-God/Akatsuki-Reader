package eu.kanade.tachiyomi.akatsuki

import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Akatsuki: hears about library migrations the moment the server records them (one made in the web UI, or in another
 * app), over the server's GraphQL subscription socket, and has [AkatsukiLibrarySync] move the entry across right away.
 * Connected while the app is on screen; the library sync's periodic check catches anything missed meanwhile.
 */
object AkatsukiMigrationFeed {
    private var job: Job? = null

    /** Wakes the worker that applies migrations; announcements that arrive while it works collapse into one. */
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private const val SUBSCRIPTION = "subscription { akatsukiMigrationRecorded { seq } }"

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch {
            launch {
                for (signal in wake) {
                    try {
                        AkatsukiLibrarySync.applyServerMigrations()
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        logcat(throwable = e) { "Akatsuki: could not apply the server's migrations" }
                    }
                }
            }
            while (true) {
                if (!AkatsukiPreferences.isConfigured || !CloudflareChallenge.isAppInForeground()) {
                    delay(30.seconds)
                    continue
                }
                val outcome = runConnection()
                // a server without the feed (older version) answers with an error: check back now and then
                delay(
                    when (outcome) {
                        Outcome.UNSUPPORTED -> 10.minutes
                        Outcome.REFUSED -> 1.minutes
                        Outcome.CLOSED -> 15.seconds
                    },
                )
            }
        }
    }

    private enum class Outcome { CLOSED, REFUSED, UNSUPPORTED }

    private suspend fun runConnection(): Outcome {
        val done = CompletableDeferred<Outcome>()
        val client = AkatsukiClient.client.newBuilder()
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url(AkatsukiClient.graphqlUrl)
            .header("Sec-WebSocket-Protocol", "graphql-transport-ws")
            .build()
        val socket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(
                        buildJsonObject {
                            put("type", "connection_init")
                            putJsonObject("payload") {
                                AkatsukiPreferences.accessToken?.takeIf { it.isNotBlank() }
                                    ?.let { put("Authorization", it) }
                            }
                        }.toString(),
                    )
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val message = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                    when (message["type"]?.jsonPrimitive?.contentOrNull) {
                        "connection_ack" -> {
                            webSocket.send(
                                buildJsonObject {
                                    put("id", "migrations")
                                    put("type", "subscribe")
                                    putJsonObject("payload") { put("query", SUBSCRIPTION) }
                                }.toString(),
                            )
                            // catch up on anything recorded while not connected
                            wake.trySend(Unit)
                        }
                        "next" -> wake.trySend(Unit)
                        "ping" -> webSocket.send("""{"type":"pong"}""")
                        "error" -> {
                            // an older server doesn't know the field; anything else is most likely an expired login,
                            // which the next ordinary request renews
                            val unknownField = "FieldUndefined" in text || "ValidationError" in text
                            logcat { "Akatsuki: the server refused the migration feed ($text)" }
                            if (!unknownField) wake.trySend(Unit)
                            done.complete(if (unknownField) Outcome.UNSUPPORTED else Outcome.REFUSED)
                            webSocket.close(1000, null)
                        }
                        "complete" -> {
                            done.complete(Outcome.CLOSED)
                            webSocket.close(1000, null)
                        }
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    done.complete(Outcome.CLOSED)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    done.complete(Outcome.CLOSED)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    done.complete(Outcome.CLOSED)
                }
            },
        )
        try {
            // leave the socket open while the app is on screen
            while (!done.isCompleted) {
                if (!CloudflareChallenge.isAppInForeground() || !AkatsukiPreferences.isConfigured) {
                    socket.close(1000, null)
                    return Outcome.CLOSED
                }
                delay(5.seconds)
            }
            return done.await()
        } finally {
            socket.cancel()
        }
    }
}
