package eu.kanade.tachiyomi.akatsuki

import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.Collections

class AkatsukiSendTest {

    private lateinit var server: HttpServer

    /** What the server saw: the priority header of each request, or "-" without one. */
    private val seen = Collections.synchronizedList(mutableListOf<String>())

    /** The server holds back this many background requests first. */
    @Volatile
    private var busyAnswers = 0

    private val http = OkHttpClient()

    /** The server answers an ordinary 503 (not holding work back). */
    @Volatile
    private var plainError = false

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/graphql") { exchange ->
            val lane = exchange.requestHeaders.getFirst(AkatsukiBackground.HEADER) ?: "-"
            seen += lane
            val busy = lane == AkatsukiBackground.VALUE && busyAnswers > 0
            if (busy) busyAnswers--
            val body = (if (busy) "busy" else "ok").toByteArray()
            exchange.responseHeaders.add("Retry-After", "1")
            if (busy) exchange.responseHeaders.add(AkatsukiBackground.LIMIT_HEADER, "1")
            if (plainError) {
                exchange.sendResponseHeaders(503, -1)
                exchange.close()
                return@createContext
            }
            exchange.sendResponseHeaders(if (busy) 503 else 200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
    }

    @AfterEach
    fun stop() = server.stop(0)

    private fun request() = Request.Builder().url("http://127.0.0.1:${server.address.port}/api/graphql").build()

    private suspend fun send(): Pair<Int, String> =
        AkatsukiClient.send(request(), { c, r -> c.newCall(r) }, { it.code to it.body.string() }, http, http)

    @Test
    fun `the user's requests go out untagged and are never retried`() = runBlocking<Unit> {
        busyAnswers = 5
        send() shouldBe (200 to "ok")
        seen shouldBe listOf("-")
    }

    @Test
    fun `background requests are tagged and wait out a busy server`() = runBlocking<Unit> {
        busyAnswers = 2
        withTimeout(30_000) { withContext(AkatsukiBackground) { send() } } shouldBe (200 to "ok")
        seen shouldBe listOf("background", "background", "background")
        AkatsukiClient.background.running shouldBe 0
    }

    @Test
    fun `an ordinary server error is not taken for being held back`() = runBlocking<Unit> {
        plainError = true
        withTimeout(10_000) { withContext(AkatsukiBackground) { send() } }.first shouldBe 503
        seen shouldBe listOf("background")
    }
}
