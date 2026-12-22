package eu.kanade.tachiyomi.ui.webview

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class CloudflareChallengePopupPolicyTest {

    @Test
    fun `page content stays hidden while the captcha has not appeared`() {
        CloudflareChallengePopupPolicy.shouldShowPage(
            hasWidget = false,
            challengePage = false,
            expanded = false,
        ) shouldBe false
    }

    @Test
    fun `only the isolated captcha is shown once it appears`() {
        CloudflareChallengePopupPolicy.shouldShowPage(
            hasWidget = true,
            challengePage = false,
            expanded = false,
        ) shouldBe true
    }

    @Test
    fun `a challenge page is shown even when its widget could not be located`() {
        CloudflareChallengePopupPolicy.shouldShowPage(
            hasWidget = false,
            challengePage = true,
            expanded = false,
        ) shouldBe true
    }

    @Test
    fun `expanding is an explicit full-page fallback`() {
        CloudflareChallengePopupPolicy.shouldShowPage(
            hasWidget = false,
            challengePage = false,
            expanded = true,
        ) shouldBe true
    }

    @Test
    fun `collapsing hides page content again when no captcha is available`() {
        CloudflareChallengePopupPolicy.shouldShowPage(
            hasWidget = false,
            challengePage = false,
            expanded = false,
        ) shouldBe false
    }

    @Test
    fun `each challenge is loaded with its own request's user agent`() {
        val first = mapOf("User-Agent" to "Agent of site A", "Accept" to "*/*")
        val second = mapOf("user-agent" to "Agent of site B")

        CloudflareChallengePopupPolicy.userAgent(first) shouldBe "Agent of site A"
        // A screen reused for another site's challenge must switch agents, whatever the header's case
        CloudflareChallengePopupPolicy.userAgent(second) shouldBe "Agent of site B"
        CloudflareChallengePopupPolicy.userAgent(mapOf("User-Agent" to " ")) shouldBe null
        CloudflareChallengePopupPolicy.userAgent(emptyMap()) shouldBe null
    }
}
