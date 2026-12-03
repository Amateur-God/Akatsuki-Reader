package eu.kanade.tachiyomi.data.connections.discord

import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

@Execution(ExecutionMode.CONCURRENT)
class DiscordExternalAssetConverterTest {

    @Test
    fun `conversion posts serialized urls and the raw user token to the application endpoint`() = runTest {
        val api = FakeDiscordApi()
        api.respond("""[{"external_asset_path":"external/abc123/cover.png"}]""")
        val converter = converter(api)
        val imageUrl = "https://example.com/cover.png?title=\"quoted\"&lang=en"

        converter.toMediaProxyUrl(imageUrl) shouldBe "mp:external/abc123/cover.png"

        val request = api.request(0)
        request.url.toString() shouldBe
            "https://discord.com/api/v9/applications/$APPLICATION_ID/external-assets"
        request.method shouldBe "POST"
        request.header("Authorization") shouldBe TOKEN
        request.body!!.contentType() shouldBe "application/json; charset=utf-8".toMediaType()
        val requestJson = Json.parseToJsonElement(request.bodyText()).jsonObject
        requestJson["urls"]!!.jsonArray.map { it.jsonPrimitive.content } shouldBe listOf(imageUrl)
    }

    @Test
    fun `response parser returns the external asset path and ignores unknown fields`() = runTest {
        val api = FakeDiscordApi()
        api.respond(
            """
            [
              {
                "url": "$IMAGE_URL",
                "external_asset_path": "external/hash/https/example.com/cover.png",
                "ignored": { "future": true }
              }
            ]
            """.trimIndent(),
        )

        converter(api).toMediaProxyUrl(IMAGE_URL) shouldBe
            "mp:external/hash/https/example.com/cover.png"
    }

    @Test
    fun `http and https urls are converted`() = runTest {
        val api = FakeDiscordApi()
        api.respond("""[{"external_asset_path":"external/http-image"}]""")
        api.respond("""[{"external_asset_path":"external/https-image"}]""")
        val converter = converter(api)

        converter.toMediaProxyUrl("http://example.com/cover.png") shouldBe "mp:external/http-image"
        converter.toMediaProxyUrl("https://example.com/cover.png") shouldBe "mp:external/https-image"
        api.requestCount shouldBe 2
    }

    @Test
    fun `already proxied large and small values are preserved without requests`() = runTest {
        val api = FakeDiscordApi()

        converter(api).convert(
            largeImageUrl = "mp:external/already-large",
            smallImageUrl = "mp:external/already-small",
        ) shouldBe DiscordRpcImages(
            largeImage = "mp:external/already-large",
            smallImage = "mp:external/already-small",
        )
        api.requestCount shouldBe 0
    }

    @Test
    fun `blank null and unsupported urls are omitted without requests`() = runTest {
        val api = FakeDiscordApi()
        val converter = converter(api)

        listOf(null, "", "   ", "not a url", "file:///cover.png", "ftp://example.com/cover.png")
            .forEach { converter.toMediaProxyUrl(it) shouldBe null }
        api.requestCount shouldBe 0
    }

    @Test
    fun `blank token omits the image without making a request`() = runTest {
        val api = FakeDiscordApi()
        val converter = converter(api, tokenProvider = { " " })

        converter.toMediaProxyUrl(IMAGE_URL) shouldBe null

        api.requestCount shouldBe 0
    }

    @Test
    fun `successful conversions are cached and repeated covers do not post again`() = runTest {
        val api = FakeDiscordApi()
        api.respond("""[{"external_asset_path":"external/cached-cover"}]""")
        val converter = converter(api)

        converter.toMediaProxyUrl(IMAGE_URL) shouldBe "mp:external/cached-cover"
        converter.toMediaProxyUrl(IMAGE_URL) shouldBe "mp:external/cached-cover"
        converter.toMediaProxyUrl(IMAGE_URL) shouldBe "mp:external/cached-cover"

        api.requestCount shouldBe 1
    }

    @Test
    fun `identical large and small icons share one successful conversion`() = runTest {
        val api = FakeDiscordApi()
        api.respond("""[{"external_asset_path":"external/app-icon"}]""")

        converter(api).convert(IMAGE_URL, IMAGE_URL) shouldBe DiscordRpcImages(
            largeImage = "mp:external/app-icon",
            smallImage = "mp:external/app-icon",
        )
        api.requestCount shouldBe 1
    }

    @Test
    fun `large and small image slots are converted independently`() = runTest {
        val api = FakeDiscordApi()
        api.respond("""[{"external_asset_path":"external/manga-cover"}]""")
        api.respond("""[{"external_asset_path":"external/app-icon"}]""")

        converter(api).convert(
            largeImageUrl = "https://example.com/manga-cover.png",
            smallImageUrl = "https://example.com/app-icon.png",
        ) shouldBe DiscordRpcImages(
            largeImage = "mp:external/manga-cover",
            smallImage = "mp:external/app-icon",
        )
        api.requestCount shouldBe 2
    }

    @Test
    fun `a failed large image is omitted without preventing the small image`() = runTest {
        val api = FakeDiscordApi()
        api.respond(code = 500, body = "server error")
        api.respond("""[{"external_asset_path":"external/app-icon"}]""")

        converter(api).convert(IMAGE_URL, SMALL_IMAGE_URL) shouldBe DiscordRpcImages(
            largeImage = null,
            smallImage = "mp:external/app-icon",
        )
    }

    @Test
    fun `a failed small image is omitted without discarding the large image`() = runTest {
        val api = FakeDiscordApi()
        api.respond("""[{"external_asset_path":"external/manga-cover"}]""")
        api.respond(code = 429, body = "rate limited")

        converter(api).convert(IMAGE_URL, SMALL_IMAGE_URL) shouldBe DiscordRpcImages(
            largeImage = "mp:external/manga-cover",
            smallImage = null,
        )
    }

    @Test
    fun `http error responses are omitted and closed`() = runTest {
        listOf(400, 401, 403, 429, 500).forEach { code ->
            val api = FakeDiscordApi()
            val body = TrackingResponseBody("private error body")
            api.respond(code = code, body = body)

            converter(api).toMediaProxyUrl(IMAGE_URL) shouldBe null

            body.closed.get() shouldBe true
        }
    }

    @Test
    fun `malformed and unusable success responses are omitted`() = runTest {
        val bodies = listOf(
            "not json",
            "{}",
            "[]",
            """[{"url":"$IMAGE_URL"}]""",
            """[{"external_asset_path":null}]""",
            """[{"external_asset_path":""}]""",
            """[{"external_asset_path":"   "}]""",
            """[{"external_asset_path":"https://example.com/not-a-proxy-path.png"}]""",
            """[{"external_asset_path":"external/Not Found"}]""",
        )

        bodies.forEach { body ->
            val api = FakeDiscordApi()
            api.respond(body)

            converter(api).toMediaProxyUrl(IMAGE_URL) shouldBe null
        }
    }

    @Test
    fun `successful responses are closed after parsing`() = runTest {
        val api = FakeDiscordApi()
        val body = TrackingResponseBody("""[{"external_asset_path":"external/closed"}]""")
        api.respond(body = body)

        converter(api).toMediaProxyUrl(IMAGE_URL) shouldBe "mp:external/closed"

        body.closed.get() shouldBe true
    }

    @Test
    fun `response use closes the response itself`() = runTest {
        val response = mockk<Response>()
        every { response.isSuccessful } returns true
        every { response.code } returns 200
        every { response.body } returns
            """[{"external_asset_path":"external/mock-close"}]""".toResponseBody()
        every { response.close() } just runs
        val call = mockk<Call>()
        every { call.enqueue(any()) } answers {
            firstArg<Callback>().onResponse(call, response)
        }
        val client = mockk<OkHttpClient>()
        every { client.newCall(any()) } returns call

        converter(client).toMediaProxyUrl(IMAGE_URL) shouldBe "mp:external/mock-close"

        verify(exactly = 1) { response.close() }
    }

    @Test
    fun `network failures omit the image and are retried on the next update`() = runTest {
        val api = FakeDiscordApi()
        api.fail()
        api.respond("""[{"external_asset_path":"external/after-offline"}]""")
        val converter = converter(api)

        converter.toMediaProxyUrl(IMAGE_URL) shouldBe null
        converter.toMediaProxyUrl(IMAGE_URL) shouldBe "mp:external/after-offline"
        converter.toMediaProxyUrl(IMAGE_URL) shouldBe "mp:external/after-offline"

        api.requestCount shouldBe 2
    }

    @Test
    fun `http failures are not cached`() = runTest {
        val api = FakeDiscordApi()
        api.respond(code = 429, body = "try later")
        api.respond("""[{"external_asset_path":"external/after-rate-limit"}]""")
        val converter = converter(api)

        converter.toMediaProxyUrl(IMAGE_URL) shouldBe null
        converter.toMediaProxyUrl(IMAGE_URL) shouldBe "mp:external/after-rate-limit"

        api.requestCount shouldBe 2
    }

    @Test
    fun `malformed responses are not cached`() = runTest {
        val api = FakeDiscordApi()
        api.respond("not json")
        api.respond("""[{"external_asset_path":"external/after-malformed"}]""")
        val converter = converter(api)

        converter.toMediaProxyUrl(IMAGE_URL) shouldBe null
        converter.toMediaProxyUrl(IMAGE_URL) shouldBe "mp:external/after-malformed"

        api.requestCount shouldBe 2
    }

    @Test
    fun `successful cache is bounded while preserving the newest conversions`() = runTest {
        val api = FakeDiscordApi()
        repeat(3) { index -> api.respond("""[{"external_asset_path":"external/$index"}]""") }
        api.respond("""[{"external_asset_path":"external/1-again"}]""")
        val converter = converter(api, cacheMaxEntries = 2)

        converter.toMediaProxyUrl("https://example.com/0.png") shouldBe "mp:external/0"
        converter.toMediaProxyUrl("https://example.com/1.png") shouldBe "mp:external/1"
        converter.toMediaProxyUrl("https://example.com/2.png") shouldBe "mp:external/2"
        converter.toMediaProxyUrl("https://example.com/1.png") shouldBe "mp:external/1"
        converter.toMediaProxyUrl("https://example.com/0.png") shouldBe "mp:external/1-again"

        api.requestCount shouldBe 4
    }

    private fun converter(
        api: FakeDiscordApi,
        tokenProvider: () -> String = { TOKEN },
        cacheMaxEntries: Int = 64,
    ) = converter(api.client, tokenProvider, cacheMaxEntries)

    private fun converter(
        client: OkHttpClient,
        tokenProvider: () -> String = { TOKEN },
        cacheMaxEntries: Int = 64,
    ) = DiscordExternalAssetConverter(
        applicationId = APPLICATION_ID,
        tokenProvider = tokenProvider,
        client = client,
        cacheMaxEntries = cacheMaxEntries,
    )

    private class FakeDiscordApi {
        private val lock = Any()
        private val requests = mutableListOf<Request>()
        private val behaviors = ArrayDeque<(Request) -> Response>()

        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val request = chain.request()
                    val behavior = synchronized(lock) {
                        requests += request
                        behaviors.removeFirst()
                    }
                    behavior(request)
                },
            )
            .build()

        val requestCount: Int
            get() = synchronized(lock) { requests.size }

        fun request(index: Int): Request = synchronized(lock) { requests[index] }

        fun respond(body: String, code: Int = 200) {
            respond(code = code, body = body.toResponseBody("application/json".toMediaType()))
        }

        fun respond(code: Int = 200, body: ResponseBody) {
            synchronized(lock) {
                behaviors += { request ->
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message("test response")
                        .body(body)
                        .build()
                }
            }
        }

        fun fail() {
            synchronized(lock) {
                behaviors += { throw IOException("offline") }
            }
        }
    }

    private class TrackingResponseBody(private val content: String) : ResponseBody() {
        val closed = AtomicBoolean(false)
        private val source = Buffer().writeUtf8(content)

        override fun contentType() = "application/json".toMediaType()

        override fun contentLength() = content.toByteArray().size.toLong()

        override fun source() = source

        override fun close() {
            closed.set(true)
            source.close()
        }
    }

    private fun Request.bodyText(): String = Buffer().also { body!!.writeTo(it) }.readUtf8()

    private companion object {
        const val APPLICATION_ID = "1558950409090113596"
        const val TOKEN = "raw-user-token"
        const val IMAGE_URL = "https://example.com/cover.png"
        const val SMALL_IMAGE_URL = "https://example.com/app-icon.png"
    }
}
