package eu.kanade.tachiyomi.network.interceptor

import kotlinx.coroutines.CompletableDeferred
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * A Cloudflare challenge handed to the UI (issue #79).
 *
 * The interceptor can solve a challenge invisibly, but some sites hand out one that needs a real
 * user (a Turnstile checkbox, an "are you human" page). When the app is in the foreground the
 * interceptor parks the request here instead, the app shows the challenge page in a popup, and the
 * request resumes as soon as the challenge is solved.
 *
 * Challenges are grouped per host: Cloudflare challenges every in-flight request to a site at
 * once, and a reader opening several pages would otherwise replace the popup with itself in a
 * burst, failing every request but the last. Requests to the site already on screen join that
 * site's session and resume together; a challenge for a different site replaces the one on
 * screen, because only one page can be shown at a time.
 *
 * A host that was just challenged stays blocked for a while (issue #185): a site that challenges
 * every single image would otherwise open a popup per page and the reader would never show a page.
 * The block is lifted as soon as a request for that host goes through without a challenge.
 *
 * The app registers [isAppInForeground] and [show] at startup — core/common cannot reference an
 * Activity — and the challenge screen is the only caller of [finish]. Every path out of the screen
 * ends in [finish], so a dismissed popup cannot leave a request waiting forever.
 */
object CloudflareChallenge {

    data class Pending(
        val url: String,
        val host: String,
        val headers: Map<String, String>,
        val result: CompletableDeferred<Boolean>,
        val previousClearance: String? = null,
    )

    /** What the interceptor should do with a challenge. */
    sealed interface Registration {
        /** Parked on the visible challenge screen; [session.result] completes when it is solved. */
        data class Session(val session: Pending) : Registration

        /** No popup is possible right now (app in the background, popup disabled): solve it invisibly. */
        data object Invisible : Registration

        /** A popup for this host was shown recently and did not help: fail instead of looping. */
        data object Blocked : Registration
    }

    /** Set by the app: true while the user is actually looking at it. */
    @Volatile
    var isAppInForeground: () -> Boolean = { false }

    /** Set by the app: opens the challenge screen. Called once per session. */
    @Volatile
    var show: ((Pending) -> Unit)? = null

    /**
     * How long a host stays blocked after its challenge popup ended. Overridable so the policy
     * can be asserted without waiting for a minute of real time.
     */
    @Volatile
    var challengeCooldownMs: Long = CloudflareChallengeThrottle.DEFAULT_COOLDOWN_MS

    private val registry = CloudflareChallengeRegistry(
        isAppInForeground = { isAppInForeground() },
        canShowPopup = { show != null },
        show = { pending -> show?.invoke(pending) },
        cooldownMs = { challengeCooldownMs },
    )

    /**
     * Registers a challenge for the UI, or says it has to be solved invisibly because no popup can
     * be shown (app in the background, or no screen registered).
     */
    fun request(
        url: String,
        headers: Map<String, String>,
        popupEnabled: Boolean = true,
        previousClearance: String? = null,
    ): Registration = registry.request(url, headers, popupEnabled, previousClearance)

    /** The pending challenge, for the activity that renders it. */
    fun current(): Pending? = registry.current()

    /** True when [currentValue] is a non-empty clearance different from the one seen before solving. */
    fun isClearanceUpdated(currentValue: String?, previousValue: String?): Boolean {
        return !currentValue.isNullOrEmpty() && currentValue != previousValue
    }

    /**
     * Resolves the challenge this screen was opened for.
     *
     * The session has to be named: a screen that was replaced by a newer one for the same site
     * must not fail that newer challenge, and only the owner of a session can end it (issue #185).
     */
    fun finish(session: Pending, solved: Boolean) = registry.finish(session, solved)

    /**
     * Marks the host as healthy again: a request for it went through without a challenge, so the
     * next challenge is a real one and gets its own popup.
     */
    fun markHealthy(host: String) = registry.markHealthy(host)
}

/**
 * The challenge registry behind [CloudflareChallenge], without the app-wide singletons around it.
 *
 * The popup, the foreground check and the cooldown are injected, so the policy can be asserted
 * against a registry of its own instead of the one the whole app shares.
 */
class CloudflareChallengeRegistry(
    private val isAppInForeground: () -> Boolean,
    private val canShowPopup: () -> Boolean,
    private val show: (CloudflareChallenge.Pending) -> Unit,
    private val cooldownMs: () -> Long = { CloudflareChallengeThrottle.DEFAULT_COOLDOWN_MS },
) {

    /** The challenge the UI should display right now, if any. */
    @Volatile
    private var pending: CloudflareChallenge.Pending? = null

    private val lock = Any()

    private val throttle = CloudflareChallengeThrottle(cooldownMs = cooldownMs)

    fun request(
        url: String,
        headers: Map<String, String>,
        popupEnabled: Boolean = true,
        previousClearance: String? = null,
    ): CloudflareChallenge.Registration {
        if (!popupEnabled) return CloudflareChallenge.Registration.Invisible
        if (!isAppInForeground()) return CloudflareChallenge.Registration.Invisible
        if (!canShowPopup()) return CloudflareChallenge.Registration.Invisible

        val host = url.toHttpUrl().host
        val session = CloudflareChallenge.Pending(
            url = url,
            host = host,
            headers = headers,
            result = CompletableDeferred(),
            previousClearance = previousClearance,
        )

        val action = synchronized(lock) {
            val current = pending
            when {
                // Same site, one shared challenge: join the session already on screen.
                current != null && current.host == host -> Action.Join(current)
                // This site was just challenged and the popup did not help. Another popup would
                // only repeat it, so the request fails and the reader says so once.
                throttle.isBlocked(host) -> Action.Blocked
                else -> {
                    // A different site: the older request gets a clean failure instead of waiting
                    // for a popup that is gone.
                    current?.result?.complete(false)
                    pending = session
                    Action.New
                }
            }
        }

        return when (action) {
            is Action.Join -> CloudflareChallenge.Registration.Session(action.session)
            Action.Blocked -> CloudflareChallenge.Registration.Blocked
            Action.New -> {
                show(session)
                CloudflareChallenge.Registration.Session(session)
            }
        }
    }

    /** The pending challenge, for the activity that renders it. */
    fun current(): CloudflareChallenge.Pending? = synchronized(lock) { pending }

    /** Resolves the challenge this screen was opened for, and only that one. */
    fun finish(session: CloudflareChallenge.Pending, solved: Boolean) {
        val owned = synchronized(lock) {
            if (pending !== session) return
            pending = null
            session
        }
        complete(owned, solved)
    }

    /** Ends the cooldown for [host]: a request for it went through without a challenge. */
    fun markHealthy(host: String) {
        throttle.release(host)
    }

    private fun complete(session: CloudflareChallenge.Pending, solved: Boolean) {
        // The popup for this host is over. A site that challenges every page must not open
        // another popup for the next page right away.
        throttle.block(session.host)
        session.result.complete(solved)
    }

    /** What [request] decided to do with a challenge. */
    private sealed interface Action {
        /** The site on screen already has a challenge; join it. */
        data class Join(val session: CloudflareChallenge.Pending) : Action

        /** The site was challenged recently and must not be challenged again right away. */
        data object Blocked : Action

        /** A challenge of its own; the popup has to be opened for it. */
        data object New : Action
    }
}
