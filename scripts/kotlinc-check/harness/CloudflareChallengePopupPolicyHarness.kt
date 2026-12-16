import eu.kanade.tachiyomi.ui.webview.CloudflareChallengePopupPolicy

fun main() {
    check(!CloudflareChallengePopupPolicy.shouldShowPage(hasWidget = false, challengePage = false, expanded = false)) {
        "FAIL: an ordinary page or manga image must not appear before a captcha is found"
    }
    check(CloudflareChallengePopupPolicy.shouldShowPage(hasWidget = true, challengePage = false, expanded = false)) {
        "FAIL: the isolated captcha must be visible once found"
    }
    check(CloudflareChallengePopupPolicy.shouldShowPage(hasWidget = false, challengePage = true, expanded = false)) {
        "FAIL: a challenge page must be visible even when its widget could not be located"
    }
    check(CloudflareChallengePopupPolicy.shouldShowPage(hasWidget = false, challengePage = false, expanded = true)) {
        "FAIL: Expand must remain an explicit full-page fallback"
    }
    println("ok: Cloudflare popup shows only the captcha unless explicitly expanded")
}
