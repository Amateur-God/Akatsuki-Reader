package eu.kanade.tachiyomi.network.interceptor

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference

// AK: the FlareSolverr /v1 wire format, as FlareSolverr.kt reads and writes it.
@Execution(ExecutionMode.CONCURRENT)
class FlareSolverrTest {

    private val json = FlareSolverr.JSON

    @Test
    fun `reads a v3 solution with expiry and unknown fields`() {
        val response = json.decodeFromString<FlareSolverr.FlareSolverResponse>(
            """
            {
              "status": "ok",
              "message": "Challenge solved!",
              "solution": {
                "url": "https://example.org/",
                "status": 200,
                "cookies": [
                  {"name": "cf_clearance", "value": "abc", "domain": ".example.org", "path": "/",
                   "expiry": 1798000000, "httpOnly": true, "secure": true, "sameSite": "None"}
                ],
                "userAgent": "Mozilla/5.0 (X11; Linux x86_64) Chrome/140.0.0.0",
                "turnstile_token": "ignored"
              },
              "startTimestamp": 1, "endTimestamp": 2, "version": "3.4.0"
            }
            """.trimIndent(),
        )

        response.status shouldBe "ok"
        val solution = response.solution
        solution shouldNotBe null
        solution!!.userAgent shouldBe "Mozilla/5.0 (X11; Linux x86_64) Chrome/140.0.0.0"
        val cookie = solution.cookies.single()
        cookie.name shouldBe "cf_clearance"
        cookie.domain shouldBe ".example.org"
        cookie.expiry shouldBe 1798000000L
        cookie.expires shouldBe null
        cookie.httpOnly shouldBe true
    }

    @Test
    fun `reads a v2 cookie with fractional expires and default path`() {
        val cookie = json.decodeFromString<FlareSolverr.FlareSolverSolutionCookie>(
            """{"name": "cf_clearance", "value": "v", "domain": "example.org", "expires": 1798000000.5}""",
        )

        cookie.expires shouldBe 1798000000.5
        cookie.expiry shouldBe null
        cookie.path shouldBe "/"
        cookie.secure shouldBe false
    }

    @Test
    fun `reads an error response without a solution`() {
        val response = json.decodeFromString<FlareSolverr.FlareSolverResponse>(
            """{"status": "error", "message": "Error: Error solving the challenge. Timeout after 60.0 seconds."}""",
        )

        response.status shouldBe "error"
        response.solution shouldBe null
        response.message shouldContain "Timeout"
    }

    @Test
    fun `writes the request with FlareSolverr's field names`() {
        val body = json.encodeToString(
            FlareSolverr.FlareSolverRequest(
                cmd = "request.get",
                url = "https://example.org/",
                maxTimeout = 60_000,
                sessionTtlMinutes = 5,
                cookies = listOf(FlareSolverr.FlareSolverCookie("session", "1")),
                returnOnlyCookies = true,
            ),
        )
        val fields = json.parseToJsonElement(body).jsonObject

        fields["cmd"]!!.jsonPrimitive.content shouldBe "request.get"
        fields["session_ttl_minutes"]!!.jsonPrimitive.content shouldBe "5"
        fields["returnOnlyCookies"]!!.jsonPrimitive.content shouldBe "true"
        body shouldNotContain "sessionTtlMinutes"
    }

    @Test
    fun `finds the v1 endpoint however the URL is written`() {
        FlareSolverr.endpoint("http://host:8191") shouldBe "http://host:8191/v1"
        FlareSolverr.endpoint(" http://host:8191/ ") shouldBe "http://host:8191/v1"
        FlareSolverr.endpoint("http://host:8191/v1") shouldBe "http://host:8191/v1"
        FlareSolverr.endpoint("http://host:8191/v1/") shouldBe "http://host:8191/v1"
    }

    @Test
    fun `writes a solution cookie as a Set-Cookie header`() {
        val header = FlareSolverr.setCookieHeader(
            FlareSolverr.FlareSolverSolutionCookie(
                name = "cf_clearance",
                value = "abc",
                domain = ".example.org",
                expiry = 1798000000L,
                httpOnly = true,
                secure = true,
            ),
        )

        header shouldBe "cf_clearance=abc; Domain=example.org; Path=/; Expires=Wed, 23 Dec 2026 04:26:40 GMT; " +
            "HttpOnly; Secure"
    }

    // OkHttp consults its public suffix list only for a cookie domain that differs from the host, and loads that list
    // through the Android platform context (registered at app start by OkHttp's androidx.startup initializer), which a
    // JVM unit test has none of. So these cases stay on the host's own domain, where the list is never needed.
    @Test
    fun `keeps only the cookies the challenged site could set`() {
        val url = "https://example.org/chapter/1".toHttpUrl()
        fun cookie(name: String, domain: String) =
            FlareSolverr.FlareSolverSolutionCookie(name = name, value = "v", domain = domain, expiry = 1798000000L)

        val cookies = FlareSolverr.siteCookies(
            url,
            listOf(
                cookie("cf_clearance", ".example.org"),
                cookie("session", "example.org"),
                cookie("planted", ".other.example"),
                cookie("subdomain_only", "www.example.org"),
            ),
        )

        cookies.map { it.name } shouldBe listOf("cf_clearance", "session")
        cookies.first().domain shouldBe "example.org"
        cookies.first().expiresAt shouldBe 1798000000_000L
    }

    @Test
    fun `accepts only a user agent that can be sent as a header`() {
        FlareSolverr.isValidUserAgent("Mozilla/5.0 (X11; Linux x86_64) Chrome/140.0.0.0") shouldBe true
        FlareSolverr.isValidUserAgent("") shouldBe false
        FlareSolverr.isValidUserAgent("   ") shouldBe false
        FlareSolverr.isValidUserAgent("Mozilla/5.0\r\nX-Injected: 1") shouldBe false
    }

    private class Loan(settingValue: String? = null) {
        val setting = InMemoryPreference(key = "default_user_agent", data = settingValue, defaultValue = STOCK)
        val adopted = InMemoryPreference<String>(key = "adopted", data = null, defaultValue = "")
        val previous = InMemoryPreference<String>(key = "previous", data = null, defaultValue = "")
        val loan = FlareSolverrUserAgentLoan({ setting }, adopted, previous)
    }

    @Test
    fun `gives back the user's own user agent when FlareSolverr fails`() {
        val state = Loan(settingValue = "My custom UA")

        state.loan.adopt(DESKTOP) shouldBe true
        state.setting.get() shouldBe DESKTOP
        // A second solve with the same or a newer FlareSolverr user agent keeps the user's value saved
        state.loan.adopt("$DESKTOP 2") shouldBe true

        state.loan.restore() shouldBe true
        state.setting.get() shouldBe "My custom UA"
        state.adopted.isSet() shouldBe false
        state.previous.isSet() shouldBe false
    }

    @Test
    fun `gives back the stock user agent when the setting was unset`() {
        val state = Loan()

        state.loan.adopt(DESKTOP) shouldBe true
        state.loan.restore() shouldBe true

        state.setting.isSet() shouldBe false
        state.setting.get() shouldBe STOCK
    }

    @Test
    fun `never touches a user agent the user set after FlareSolverr borrowed the setting`() {
        val state = Loan(settingValue = "Old custom UA")

        state.loan.adopt(DESKTOP)
        state.setting.set("Newer custom UA")

        state.loan.restore() shouldBe false
        state.setting.get() shouldBe "Newer custom UA"
        // Nothing left over to give back later
        state.loan.restore() shouldBe false
    }

    @Test
    fun `nothing to give back when FlareSolverr never borrowed the setting`() {
        val state = Loan(settingValue = "My custom UA")

        state.loan.restore() shouldBe false
        state.setting.get() shouldBe "My custom UA"
    }

    private companion object {
        const val STOCK = "stock UA"
        const val DESKTOP = "Mozilla/5.0 (X11; Linux x86_64) Chrome/140.0.0.0"
    }
}
