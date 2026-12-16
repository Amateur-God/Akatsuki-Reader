import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallengePageSignal
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallengeRegistry
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallengeThrottle
import eu.kanade.tachiyomi.network.interceptor.CloudflareWidgetBounds

fun main() {
    // The cooldown: a host stays blocked after its popup, and the block ends when it expires or
    // when a request for that host goes through (issue #185).
    var now = 0L
    val throttle = CloudflareChallengeThrottle(cooldownMs = { 1_000L }, now = { now })
    check(!throttle.isBlocked("mangadot.to")) { "FAIL: a host that was never challenged must not be blocked" }
    throttle.block("mangadot.to")
    check(throttle.isBlocked("mangadot.to")) { "FAIL: a host that was just challenged must be blocked" }
    check(!throttle.isBlocked("other.example")) { "FAIL: the block belongs to one host only" }
    now += 999L
    check(throttle.isBlocked("mangadot.to")) { "FAIL: the block must last for the whole cooldown" }
    now += 1L
    check(!throttle.isBlocked("mangadot.to")) { "FAIL: the block must end when the cooldown is over" }
    throttle.block("mangadot.to")
    throttle.release("mangadot.to")
    check(!throttle.isBlocked("mangadot.to")) { "FAIL: a host whose request went through must be free again" }

    // The registry: one popup per site, a second popup does not cancel the first one's challenge,
    // and a site that was just challenged is not challenged again right away.
    var shown = 0
    val registry = CloudflareChallengeRegistry(
        isAppInForeground = { true },
        canShowPopup = { true },
        show = { shown++ },
        cooldownMs = { 60_000L },
    )

    val first = registry.request(
        url = "https://mangadot.to/chapters/manga_1/chapter_1/001.webp",
        headers = emptyMap(),
        popupEnabled = true,
    )
    check(first is CloudflareChallenge.Registration.Session) { "FAIL: a challenge in the foreground opens a popup" }
    check(shown == 1) { "FAIL: exactly one popup per challenge" }

    val sameSite = registry.request(
        url = "https://mangadot.to/chapters/manga_1/chapter_1/002.webp",
        headers = emptyMap(),
        popupEnabled = true,
    )
    check(sameSite is CloudflareChallenge.Registration.Session) { "FAIL: a second page of the same site joins the popup" }
    check((sameSite as CloudflareChallenge.Registration.Session).session.result === first.session.result) {
        "FAIL: the pages of one site share one challenge"
    }
    check(shown == 1) { "FAIL: the second page must not open a second popup" }

    // Another site takes over the screen. The old request fails cleanly, and the screen that was
    // replaced must not resolve the challenge that took over (issue #185).
    val other = registry.request(
        url = "https://other.example/chapter/1",
        headers = emptyMap(),
        popupEnabled = true,
    )
    check(other is CloudflareChallenge.Registration.Session) { "FAIL: another site opens its own popup" }
    check(first.session.result.isCompleted) { "FAIL: the request waiting for the replaced popup has to fail" }
    registry.finish(first.session, false)
    check(!other.session.result.isCompleted) {
        "FAIL: the replaced screen must not resolve the challenge that took over"
    }

    // Once a popup for a site ended, the next page of that site must not open another one.
    registry.finish(other.session, false)
    val blocked = registry.request(
        url = "https://other.example/chapter/2",
        headers = emptyMap(),
        popupEnabled = true,
    )
    check(blocked is CloudflareChallenge.Registration.Blocked) {
        "FAIL: a site that was just challenged must not open a popup for every page"
    }

    // A request that goes through proves the clearance works.
    registry.markHealthy("other.example")
    val healthy = registry.request(
        url = "https://other.example/chapter/3",
        headers = emptyMap(),
        popupEnabled = true,
    )
    check(healthy is CloudflareChallenge.Registration.Session) {
        "FAIL: a site whose request went through must be challenged again with a popup"
    }

    // The page messages the injected script posts.
    val widget = CloudflareChallengePageSignal.parse("widget:10,20,300,60")
    check(widget is CloudflareChallengePageSignal.Widget) { "FAIL: the widget message must be understood" }
    check((widget as CloudflareChallengePageSignal.Widget).bounds == CloudflareWidgetBounds(10f, 20f, 300f, 60f)) {
        "FAIL: the widget bounds must survive the message"
    }
    check(CloudflareChallengePageSignal.parse("challenge:1") == CloudflareChallengePageSignal.ChallengePage) {
        "FAIL: a challenge page must be reported"
    }
    check(CloudflareChallengePageSignal.parse("something else") == null) {
        "FAIL: an unknown message must be ignored"
    }
    check(CloudflareChallengePageSignal.parse("widget:1,2,3") == null) {
        "FAIL: malformed widget bounds must be ignored"
    }

    println("ok: Cloudflare challenges are grouped per site, blocked after a failed attempt and solved by the page itself")
}
