package eu.kanade.tachiyomi.network.interceptor

/**
 * Decides which Cloudflare clearance a challenged request should use.
 *
 * Cloudflare challenges every in-flight request to a site at once, so a second request can solve
 * the site while this one is still waiting for its answer. Clearing the clearance blindly then
 * throws away the newer one and opens another challenge for the same site — the race that made
 * library updates serialize every entry of a source (issue #121). Comparing the clearance the
 * request actually sent with the one the jar holds now tells the two cases apart without any
 * locking around the network call.
 *
 * Kept free of Android and OkHttp types so the decision can be asserted directly.
 */
object CloudflareClearance {

    /**
     * The clearance the challenged request actually sent, read from its `Cookie` header.
     *
     * The interceptor's own request does not carry it — OkHttp's bridge interceptor adds cookies
     * from the jar after application interceptors run — so this reads the request that produced
     * the challenge response instead. An empty value counts as not sent: it is what a previous
     * deletion left behind, not a clearance the server could have accepted.
     */
    fun sentClearance(cookieHeader: String?, cookieName: String = COOKIE_NAME): String? {
        if (cookieHeader.isNullOrBlank()) return null
        return cookieHeader.split(';')
            .firstOrNull { it.substringBefore('=').trim() == cookieName }
            ?.substringAfter('=', "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    /**
     * True when the jar now holds a clearance this request did not send: another request already
     * solved the site, so the stored one is newer and this request should be retried with it
     * rather than clearing it and solving again.
     */
    fun shouldReuseStored(storedValue: String?, sentValue: String?): Boolean {
        return CloudflareChallenge.isClearanceUpdated(storedValue, sentValue)
    }

    const val COOKIE_NAME = "cf_clearance"
}
