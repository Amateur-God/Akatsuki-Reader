package eu.kanade.tachiyomi.ui.webview

/**
 * Decides when the challenge page itself may be visible in the popup.
 *
 * A manga image or an ordinary page stays hidden: presenting it as a verification would only
 * confuse. A Cloudflare challenge is shown even without a located widget, because a Turnstile the
 * script cannot reach still has to be visible to the user (issue #185).
 */
internal object CloudflareChallengePopupPolicy {

    fun shouldShowPage(hasWidget: Boolean, challengePage: Boolean, expanded: Boolean): Boolean {
        return expanded || hasWidget || challengePage
    }
}
