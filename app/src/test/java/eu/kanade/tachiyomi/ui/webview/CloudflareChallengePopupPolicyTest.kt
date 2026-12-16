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
}
