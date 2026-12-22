package eu.kanade.tachiyomi.ui.webview

/**
 * Decides when the challenge page itself may be visible in the popup, and which user agent it
 * loads with.
 *
 * A manga image or an ordinary page stays hidden: presenting it as a verification would only
 * confuse. A Cloudflare challenge is shown even without a located widget, because a Turnstile the
 * script cannot reach still has to be visible to the user.
 */
internal object CloudflareChallengePopupPolicy {

    fun shouldShowPage(hasWidget: Boolean, challengePage: Boolean, expanded: Boolean): Boolean {
        return expanded || hasWidget || challengePage
    }

    /** The user agent of the request a challenge came from, or null when it sent none. */
    fun userAgent(headers: Map<String, String>): String? {
        return headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value
            ?.takeIf { it.isNotBlank() }
    }
}
