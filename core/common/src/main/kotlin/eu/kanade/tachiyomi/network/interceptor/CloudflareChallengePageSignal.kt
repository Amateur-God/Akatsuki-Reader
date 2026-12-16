package eu.kanade.tachiyomi.network.interceptor

/**
 * A message the challenge page's injected script sends back to the app.
 *
 * The script reports where the verification widget sits, and whether the loaded page is a
 * Cloudflare challenge at all. The second signal matters for issue #185: a challenge page that
 * cannot be sized (a Turnstile inside an unreachable frame) still has to be shown, otherwise the
 * user is left with a spinner and no way to verify. A manga image or an ordinary page is not a
 * challenge and keeps the page hidden.
 */
sealed interface CloudflareChallengePageSignal {

    /** The verification widget was found; [bounds] is where it sits. */
    data class Widget(val bounds: CloudflareWidgetBounds) : CloudflareChallengePageSignal

    /** The loaded page is a Cloudflare challenge and needs the user. */
    data object ChallengePage : CloudflareChallengePageSignal

    companion object {
        const val CHALLENGE_PREFIX = "challenge:"
        private const val CHALLENGE_MARKER = "1"

        /** Parses a message posted by the injected script; null for anything else. */
        fun parse(message: String): CloudflareChallengePageSignal? {
            CloudflareWidgetBounds.parse(message)?.let { return Widget(it) }
            if (message.startsWith(CHALLENGE_PREFIX) && message.removePrefix(CHALLENGE_PREFIX) == CHALLENGE_MARKER) {
                return ChallengePage
            }
            return null
        }
    }
}
