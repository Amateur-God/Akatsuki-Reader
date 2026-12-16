package eu.kanade.tachiyomi.network.interceptor

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class CloudflareChallengeTest {

    private fun registry(
        foreground: Boolean = true,
        cooldownMs: Long = 0L,
        onShow: (CloudflareChallenge.Pending) -> Unit = {},
    ) = CloudflareChallengeRegistry(
        isAppInForeground = { foreground },
        canShowPopup = { true },
        show = onShow,
        cooldownMs = { cooldownMs },
    )

    @Test
    fun `popup preference gates registration and previous clearance is preserved`() {
        var shown: CloudflareChallenge.Pending? = null
        val registry = registry { shown = it }

        val invisible = registry.request(
            url = "https://example.com/chapter/1",
            headers = emptyMap(),
            popupEnabled = false,
            previousClearance = "stale",
        )
        invisible shouldBe CloudflareChallenge.Registration.Invisible
        shown shouldBe null

        val registration = registry.request(
            url = "https://example.com/chapter/1",
            headers = emptyMap(),
            popupEnabled = true,
            previousClearance = "stale",
        )

        val session = registration.shouldBeInstanceOf<CloudflareChallenge.Registration.Session>().session
        session.result shouldBe shown?.result
        shown?.host shouldBe "example.com"
        shown?.previousClearance shouldBe "stale"
    }

    @Test
    fun `no popup is registered while the app is in the background`() {
        val registry = registry(foreground = false)

        registry.request(
            url = "https://example.com/chapter/1",
            headers = emptyMap(),
            popupEnabled = true,
        ) shouldBe CloudflareChallenge.Registration.Invisible
    }

    @Test
    fun `a host that was just challenged is not challenged again right away`() {
        val registry = registry(cooldownMs = 60_000L)

        val session = registry.request(
            url = "https://blocked.example/chapter/1",
            headers = emptyMap(),
            popupEnabled = true,
        ).shouldBeInstanceOf<CloudflareChallenge.Registration.Session>().session
        registry.finish(session, false)

        // The popup for this site just ended and did not get through: another popup would only
        // repeat it, so the next request fails instead of looping (issue #185).
        registry.request(
            url = "https://blocked.example/chapter/2",
            headers = emptyMap(),
            popupEnabled = true,
        ) shouldBe CloudflareChallenge.Registration.Blocked

        // Another site is unaffected.
        registry.request(
            url = "https://other.example/chapter/1",
            headers = emptyMap(),
            popupEnabled = true,
        ).shouldBeInstanceOf<CloudflareChallenge.Registration.Session>()

        // A request that goes through proves the clearance works, so the next challenge is a
        // real one and gets its own popup.
        registry.markHealthy("blocked.example")
        registry.request(
            url = "https://blocked.example/chapter/3",
            headers = emptyMap(),
            popupEnabled = true,
        ).shouldBeInstanceOf<CloudflareChallenge.Registration.Session>()
    }

    @Test
    fun `a replaced screen never fails the challenge that replaced it`() {
        val registry = registry()

        val first = registry.request(
            url = "https://replaced.example/chapter/1",
            headers = emptyMap(),
            popupEnabled = true,
        ).shouldBeInstanceOf<CloudflareChallenge.Registration.Session>().session

        // Another site takes over the screen.
        val second = registry.request(
            url = "https://other.example/chapter/1",
            headers = emptyMap(),
            popupEnabled = true,
        ).shouldBeInstanceOf<CloudflareChallenge.Registration.Session>().session

        // The screen for the first site is torn down. It must not fail the challenge that is on
        // screen now (issue #185).
        registry.finish(first, false)

        registry.current() shouldBe second
        second.result.isCompleted shouldBe false
        first.result.getCompleted() shouldBe false
    }

    @Test
    fun `requests for the same site share one challenge`() {
        var shown = 0
        val registry = registry { shown++ }

        val first = registry.request(
            url = "https://shared.example/chapter/1",
            headers = emptyMap(),
            popupEnabled = true,
        ).shouldBeInstanceOf<CloudflareChallenge.Registration.Session>().session

        val second = registry.request(
            url = "https://shared.example/chapter/2",
            headers = emptyMap(),
            popupEnabled = true,
        ).shouldBeInstanceOf<CloudflareChallenge.Registration.Session>().session

        second.result shouldBe first.result
        shown shouldBe 1
    }

    @Test
    fun `a challenge for another site fails the request waiting for the old one`() {
        val registry = registry()

        val first = registry.request(
            url = "https://old.example/chapter/1",
            headers = emptyMap(),
            popupEnabled = true,
        ).shouldBeInstanceOf<CloudflareChallenge.Registration.Session>().session

        registry.request(
            url = "https://new.example/chapter/1",
            headers = emptyMap(),
            popupEnabled = true,
        ).shouldBeInstanceOf<CloudflareChallenge.Registration.Session>()

        first.result.getCompleted() shouldBe false
    }

    @Test
    fun `clearance counts as updated only when it changed and is not empty`() {
        CloudflareChallenge.isClearanceUpdated("new", "old") shouldBe true
        CloudflareChallenge.isClearanceUpdated("same", "same") shouldBe false
        CloudflareChallenge.isClearanceUpdated("", "old") shouldBe false
        CloudflareChallenge.isClearanceUpdated(null, "old") shouldBe false
        CloudflareChallenge.isClearanceUpdated("new", null) shouldBe true
    }

    @Test
    fun `finishing a session completes its request`() {
        val registry = registry()

        val session = registry.request(
            url = "https://finished.example/chapter/1",
            headers = emptyMap(),
            popupEnabled = true,
        ).shouldBeInstanceOf<CloudflareChallenge.Registration.Session>().session

        registry.finish(session, true)

        session.result.isCompleted shouldBe true
        session.result.getCompleted() shouldBe true
        registry.current() shouldBe null
    }
}
