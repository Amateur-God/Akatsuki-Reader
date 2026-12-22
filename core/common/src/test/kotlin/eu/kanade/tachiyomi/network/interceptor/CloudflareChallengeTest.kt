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
        // repeat it, so the next request fails instead of looping.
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
        // screen now.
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

    @Test
    fun `a session no screen claimed is ended when its request stops waiting`() {
        val registry = registry(cooldownMs = 60_000L)

        val session = registry.request(
            url = "https://unclaimed.example/chapter/1",
            headers = emptyMap(),
            deadlineMillis = 1_000L,
        ).shouldBeInstanceOf<CloudflareChallenge.Registration.Session>().session
        session.deadlineMillis shouldBe 1_000L

        registry.abandonIfUnclaimed(session) shouldBe true
        session.result.getCompleted() shouldBe false
        registry.current() shouldBe null

        // The next challenge for the host must not join the abandoned session and wait for nothing
        registry.request(
            url = "https://unclaimed.example/chapter/2",
            headers = emptyMap(),
        ) shouldBe CloudflareChallenge.Registration.Blocked
    }

    @Test
    fun `a claimed session is left to its screen`() {
        val registry = registry()

        val session = registry.request(
            url = "https://claimed.example/chapter/1",
            headers = emptyMap(),
        ).shouldBeInstanceOf<CloudflareChallenge.Registration.Session>().session
        registry.claim() shouldBe session

        registry.abandonIfUnclaimed(session) shouldBe false
        session.result.isCompleted shouldBe false
        registry.current() shouldBe session

        registry.finish(session, true)
        session.result.getCompleted() shouldBe true
    }

    @Test
    fun `the popup waits only for what is left of the call timeout`() {
        // No call timeout: the popup's own limit
        visibleChallengeWaitMs(null) shouldBe VISIBLE_CHALLENGE_TIMEOUT_MS
        // Plenty left: still the popup's own limit
        visibleChallengeWaitMs(600_000L) shouldBe VISIBLE_CHALLENGE_TIMEOUT_MS
        // After FlareSolverr and the invisible WebView took most of it: what is left, minus the retry's share
        visibleChallengeWaitMs(30_000L) shouldBe 30_000L - RETRY_RESERVE_MS
        // Too little left for a person to answer: no popup
        visibleChallengeWaitMs(RETRY_RESERVE_MS + MIN_VISIBLE_CHALLENGE_MS - 1) shouldBe null
        visibleChallengeWaitMs(-5_000L) shouldBe null
    }

    @Test
    fun `FlareSolverr leaves the popup its share of the call timeout`() {
        val max = FlareSolverr.MAX_TIMEOUT_MS
        // No popup possible, or no call timeout: FlareSolverr's own default
        flareSolverrTimeoutMs(120_000L, popupAvailable = false) shouldBe max
        flareSolverrTimeoutMs(null, popupAvailable = true) shouldBe max
        // The app's 120 s call: FlareSolverr gets 55 s, so a failed solve still leaves the popup its 45 s
        val fresh = flareSolverrTimeoutMs(120_000L, popupAvailable = true)
        fresh shouldBe (120_000L - RETRY_RESERVE_MS - POPUP_SHARE_MS - FLARESOLVERR_OVERHEAD_MS).toInt()
        val left = 120_000L - fresh - FLARESOLVERR_OVERHEAD_MS
        visibleChallengeWaitMs(left) shouldBe POPUP_SHARE_MS
        // Never past its default, never below a usable minimum
        flareSolverrTimeoutMs(600_000L, popupAvailable = true) shouldBe max
        flareSolverrTimeoutMs(20_000L, popupAvailable = true) shouldBe MIN_FLARESOLVERR_TIMEOUT_MS.toInt()
    }

    @Test
    fun `a popup is forecast only where request would show or join one`() {
        registry(foreground = false).popupAvailable("example.com") shouldBe false
        registry().popupAvailable("example.com", popupEnabled = false) shouldBe false

        val registry = registry(cooldownMs = 60_000L)
        registry.popupAvailable("example.com") shouldBe true
        val session = registry.request(url = "https://example.com/1", headers = emptyMap())
            .shouldBeInstanceOf<CloudflareChallenge.Registration.Session>().session
        // On screen: a second request for the site joins it
        registry.popupAvailable("example.com") shouldBe true
        registry.finish(session, false)
        // Cooling down: request would answer Blocked
        registry.popupAvailable("example.com") shouldBe false
        registry.popupAvailable("other.example") shouldBe true
    }
}
