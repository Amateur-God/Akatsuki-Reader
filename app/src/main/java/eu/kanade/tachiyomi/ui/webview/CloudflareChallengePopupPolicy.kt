package eu.kanade.tachiyomi.ui.webview

/** Decides when the challenge page itself may be visible in the popup. */
internal object CloudflareChallengePopupPolicy {

    fun shouldShowPage(hasWidget: Boolean, expanded: Boolean): Boolean = expanded || hasWidget
}
