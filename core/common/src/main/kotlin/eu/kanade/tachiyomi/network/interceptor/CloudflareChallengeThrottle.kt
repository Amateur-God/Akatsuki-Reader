package eu.kanade.tachiyomi.network.interceptor

import java.util.concurrent.ConcurrentHashMap

/**
 * Per-host cooldown for the visible Cloudflare challenge popup (issue #185).
 *
 * A site that challenges every image would otherwise open a new popup for every page: the popup
 * closes, the request is challenged again and the next page opens another one, so the reader never
 * gets a page and the user cannot even read the failure message. A host that was just challenged
 * stays blocked for [cooldownMs], and [release] clears the block as soon as a request for that host
 * goes through without a challenge — the clearance works, so the next challenge is a real one.
 *
 * Pure policy with an injected clock, so it can be asserted without an Android runtime.
 */
internal class CloudflareChallengeThrottle(
    private val cooldownMs: () -> Long = { DEFAULT_COOLDOWN_MS },
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    private val blockedUntil = ConcurrentHashMap<String, Long>()

    /** True while [host] is still cooling down after a challenge popup. */
    fun isBlocked(host: String): Boolean = (blockedUntil[host] ?: Long.MIN_VALUE) > now()

    /** Starts the cooldown for [host]. */
    fun block(host: String) {
        blockedUntil[host] = now() + cooldownMs()
    }

    /** Ends the cooldown for [host] early, e.g. because its clearance worked. */
    fun release(host: String) {
        blockedUntil.remove(host)
    }

    companion object {
        /** Long enough that a reader asking for thirty pages opens one popup, not thirty. */
        const val DEFAULT_COOLDOWN_MS = 60_000L
    }
}
