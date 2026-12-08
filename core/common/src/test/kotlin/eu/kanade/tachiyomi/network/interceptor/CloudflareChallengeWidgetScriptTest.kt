package eu.kanade.tachiyomi.network.interceptor

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class CloudflareChallengeWidgetScriptTest {

    private val script = CloudflareChallengeWidgetScript.SOURCE

    @Test
    fun `script locates verification widgets including closed shadow root containers`() {
        listOf(
            "challenges.cloudflare.com",
            ".cf-turnstile",
            "[id^=\"cf-chl-widget\"]",
            "cf-turnstile-response",
            "data-sitekey",
            "shadowRoot",
        ).forEach { snippet ->
            (snippet in script) shouldBe true
        }
    }

    @Test
    fun `script hides siblings instead of removing them and reports widget bounds`() {
        ("'display', 'none', 'important'" in script) shouldBe true
        (".remove()" in script) shouldBe false
        ("mihon?.postMessage(text)" in script) shouldBe true
        ("'widget:'" in script) shouldBe true
    }
}
