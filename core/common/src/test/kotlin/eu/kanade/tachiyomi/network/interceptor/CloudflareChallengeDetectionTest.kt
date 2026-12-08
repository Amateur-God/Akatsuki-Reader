package eu.kanade.tachiyomi.network.interceptor

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class CloudflareChallengeDetectionTest {

    private fun challengeResponse(
        code: Int = 403,
        server: String? = "cloudflare",
        mitigated: String? = null,
        body: String = "",
    ): Boolean = CloudflareChallengeDetection.isChallengeResponse(
        code = code,
        server = server,
        mitigated = mitigated,
        body = body,
        baseUri = "https://example.com/chapter/1",
    )

    @Test
    fun `ordinary cloudflare forbidden is not mistaken for a challenge`() {
        challengeResponse() shouldBe false
    }

    @Test
    fun `ordinary source forbidden is not mistaken for a challenge`() {
        challengeResponse(server = "nginx") shouldBe false
        challengeResponse(server = null) shouldBe false
    }

    @Test
    fun `unrelated response codes are not challenges`() {
        challengeResponse(code = 401, mitigated = "challenge") shouldBe false
        challengeResponse(code = 200, body = "<div id=\"challenge-error-title\">x</div>") shouldBe false
        challengeResponse(code = 503, server = "cloudflare", body = "") shouldBe false
    }

    @Test
    fun `official cf mitigated challenge header is recognised`() {
        challengeResponse(mitigated = "challenge") shouldBe true
        challengeResponse(code = 503, mitigated = "CHALLENGE") shouldBe true
        challengeResponse(mitigated = "block") shouldBe false
    }

    @Test
    fun `legacy challenge markers are still recognised`() {
        challengeResponse(body = "<div id=\"challenge-error-title\">Verification</div>") shouldBe true
        challengeResponse(code = 503, body = "<div id=\"challenge-error-text\">Verification</div>") shouldBe true
        challengeResponse(body = "<p>challenge-error-title</p>") shouldBe false
    }

    @Test
    fun `cloudflare server names are matched case insensitively`() {
        challengeResponse(
            server = "Cloudflare",
            body = "<div id=\"challenge-error-title\">x</div>",
        ) shouldBe true
        challengeResponse(
            server = "cloudflare-nginx",
            body = "<div id=\"challenge-error-text\">x</div>",
        ) shouldBe true
    }

    @Test
    fun `a geo block or plain error page is not a challenge`() {
        challengeResponse(body = "<div id=\"geo-block\">Not available</div>") shouldBe false
        challengeResponse(code = 503, body = "<html><body>Temporarily unavailable</body></html>") shouldBe false
    }
}

@Execution(ExecutionMode.CONCURRENT)
class CloudflareClearanceTest {

    @Test
    fun `clearance must be non-empty and changed`() {
        CloudflareChallenge.isClearanceUpdated(currentValue = null, previousValue = null) shouldBe false
        CloudflareChallenge.isClearanceUpdated(currentValue = "", previousValue = null) shouldBe false
        CloudflareChallenge.isClearanceUpdated(currentValue = "new", previousValue = null) shouldBe true
        CloudflareChallenge.isClearanceUpdated(currentValue = "same", previousValue = "same") shouldBe false
        CloudflareChallenge.isClearanceUpdated(currentValue = "new", previousValue = "old") shouldBe true
        CloudflareChallenge.isClearanceUpdated(currentValue = "new", previousValue = "") shouldBe true
    }
}
