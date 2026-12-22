package eu.kanade.tachiyomi.ui.webview

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallengePageSignal
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallengeWidgetScript
import eu.kanade.tachiyomi.network.interceptor.CloudflareWidgetBounds
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.util.system.WebViewUtil
import eu.kanade.tachiyomi.util.system.setDefaultSettings
import eu.kanade.tachiyomi.util.system.setUserAgent
import eu.kanade.tachiyomi.util.view.setComposeContent
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Visible Cloudflare challenge.
 *
 * The page keeps the original request's user agent, headers and shared cookie jar. Cloudflare ties
 * `cf_clearance` to the user agent, so solving with a different agent would produce clearance this
 * app cannot reuse. Unrelated page content is hidden when the verification widget can be located.
 * Until then the attached WebView stays invisible behind a loading indicator, so an image or other
 * non-challenge response is never presented as a captcha; Expand reveals the page only on request.
 * A page that is itself a Cloudflare challenge is shown even when its widget could not be located:
 * a Turnstile the script cannot reach still has to be visible to the user.
 *
 * A changed `cf_clearance` value resumes parked requests, and so does a page that loaded without
 * an error: Cloudflare does not always hand out a new clearance, and waiting for one that never
 * comes would leave the reader hanging until the timeout. Cancelling or destroying the popup fails
 * the requests it owns rather than silently retrying them invisibly, and a popup that was replaced
 * by a newer one for the same site never fails that newer challenge. The popup closes itself at
 * the deadline of the request that opened it, so it does not ask for a solve after that request
 * has timed out. A request cancelled earlier (the reader was left) keeps it open until then.
 *
 * Popup layout, verification-widget discovery, expand/retry controls and cancel semantics were
 * reworked with reference to xkana-shii/komikku `CloudflareChallengeDialog` and
 * `ChallengeWidgetScript`, original author kana-shii (deiimos.mars@gmail.com), Apache-2.0.
 */
class CloudflareChallengeActivity : BaseActivity() {

    private var webView: WebView? = null
    private var session: CloudflareChallenge.Pending? = null
    private var challengeJob: Job? = null
    private var challengeWidget by mutableStateOf<CloudflareWidgetBounds?>(null)
    private var challengePage by mutableStateOf(false)
    private var challengeHost by mutableStateOf("")

    /** The page in the WebView is a Cloudflare challenge and needs the user. */
    @Volatile
    private var challengePageDetected = false

    /** The main frame finished loading without an HTTP error. */
    @Volatile
    private var pageLoaded = false

    /** The main frame came back with an error status, e.g. the challenge page itself. */
    @Volatile
    private var mainFrameError = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val session = CloudflareChallenge.claim()
        if (session == null) {
            // Another screen owns the challenge now, or it was already resolved.
            finish()
            return
        }
        if (!WebViewUtil.supportsWebView(this)) {
            CloudflareChallenge.finish(session, false)
            finish()
            return
        }

        // Owned from here on, so onDestroy ends it even if the page cannot be built
        this.session = session

        val page = WebView(this).apply {
            setDefaultSettings()
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    mainFrameError = false
                    pageLoaded = false
                    runOnUiThread { challengePage = false }
                    challengePageDetected = false
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?,
                ) {
                    if (request?.isForMainFrame == true) {
                        // The challenge page itself is served with an error status; a page that
                        // loads cleanly is the one that got through.
                        mainFrameError = true
                    }
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (!mainFrameError) {
                        pageLoaded = true
                    }
                    view.evaluateJavascript(CloudflareChallengeWidgetScript.SOURCE, null)
                }
            }
            addJavascriptInterface(
                object {
                    @Suppress("unused")
                    @JavascriptInterface
                    fun postMessage(event: String) {
                        when (val signal = CloudflareChallengePageSignal.parse(event)) {
                            is CloudflareChallengePageSignal.Widget ->
                                runOnUiThread { challengeWidget = signal.bounds }

                            CloudflareChallengePageSignal.ChallengePage -> {
                                challengePageDetected = true
                                runOnUiThread { challengePage = true }
                            }

                            null -> Unit
                        }
                    }
                },
                "mihon",
            )
        }
        webView = page

        setComposeContent {
            CloudflareChallengeContent(
                webView = page,
                host = challengeHost,
                widget = challengeWidget,
                challengePage = challengePage,
                onCancel = { cancelChallenge() },
                onRetry = { retryChallenge() },
            )
        }

        bindSession(page, session)
    }

    /**
     * The screen is reused for a newer challenge, possibly of another site: the intent that
     * started it carries no data, so the new challenge is picked up from the shared session.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val session = CloudflareChallenge.claim()
        if (session == null) {
            // The challenge on screen was already resolved or replaced, and nothing is pending
            if (this.session?.result?.isCompleted == true) finish()
            return
        }
        if (session === this.session) return
        webView?.let { bindSession(it, session) }
    }

    /**
     * Shows [session] in [page]. Every session the screen takes goes through here, so each one is
     * loaded with its own request's user agent: Cloudflare ties `cf_clearance` to it, and a page
     * reused from another site's challenge would otherwise keep that site's agent.
     */
    private fun bindSession(page: WebView, session: CloudflareChallenge.Pending) {
        this.session = session
        challengeHost = session.host
        challengeWidget = null
        challengePage = false
        challengePageDetected = false
        pageLoaded = false
        mainFrameError = false
        // Empty would make Chromium fall back to its own agent, which does not match the OkHttp
        // one the clearance cookie is issued for. setUserAgent also matches the Sec-CH-UA client
        // hints to it, as the invisible WebView does.
        val userAgent = CloudflareChallengePopupPolicy.userAgent(session.headers)
        if (userAgent != null) page.setUserAgent(userAgent) else page.settings.userAgentString = null
        page.loadUrl(session.url, session.headers)
        awaitChallenge(session)
    }

    override fun onDestroy() {
        // Back, cancel, timeout, clearance and window destruction all pass through here. It only
        // ever ends the challenge this screen was opened for: a screen that was replaced by a
        // newer one must not fail that newer challenge.
        session?.let { CloudflareChallenge.finish(it, false) }
        challengeJob?.cancel()
        challengeJob = null
        webView?.let { page ->
            runCatching { page.removeJavascriptInterface("mihon") }
            (page.parent as? ViewGroup)?.removeView(page)
            page.stopLoading()
            page.destroy()
        }
        webView = null
        super.onDestroy()
    }

    private fun cancelChallenge() {
        session?.let { CloudflareChallenge.finish(it, false) }
        finish()
    }

    private fun retryChallenge() {
        challengeWidget = null
        challengePage = false
        challengePageDetected = false
        pageLoaded = false
        mainFrameError = false
        webView?.reload()
    }

    /**
     * Waits for the challenge to be solved, either by a new clearance cookie or by a page that
     * loaded without an error, until the request that opened it stops waiting.
     */
    private fun awaitChallenge(session: CloudflareChallenge.Pending) {
        challengeJob?.cancel()
        // On the main thread: the loop only reads a few flags and the cookie store between delays
        challengeJob = lifecycleScope.launch {
            var loadedSince = 0L
            while (System.currentTimeMillis() < session.deadlineMillis) {
                if (hasClearance(session.url, session.previousClearance)) {
                    CloudflareChallenge.finish(session, true)
                    finish()
                    return@launch
                }
                if (pageLoaded && !challengePageDetected) {
                    // The page loaded, but the script may still report a challenge page a moment
                    // later; wait for that answer before calling the challenge solved.
                    if (loadedSince == 0L) {
                        loadedSince = System.currentTimeMillis()
                    } else if (System.currentTimeMillis() - loadedSince >= PAGE_LOADED_GRACE_MS) {
                        CloudflareChallenge.finish(session, true)
                        finish()
                        return@launch
                    }
                } else {
                    loadedSince = 0L
                }
                delay(POLL_INTERVAL_MS)
            }
            CloudflareChallenge.finish(session, false)
            finish()
        }
    }

    private fun hasClearance(url: String, previousClearance: String?): Boolean = runCatching {
        val currentClearance = Injekt.get<NetworkHelper>().cookieJar
            .get(url.toHttpUrl())
            .firstOrNull { it.name == "cf_clearance" }
            ?.value
        CloudflareChallenge.isClearanceUpdated(currentClearance, previousClearance)
    }.getOrDefault(false)

    companion object {
        private const val POLL_INTERVAL_MS = 400L

        // Long enough for the injected script to answer whether the loaded page is a challenge.
        private const val PAGE_LOADED_GRACE_MS = 1_500L

        fun newIntent(context: Context): Intent {
            return Intent(context, CloudflareChallengeActivity::class.java).apply {
                // Started from an OkHttp thread against the application context.
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
    }
}

// AK -->
@Composable
private fun CloudflareChallengeContent(
    webView: WebView,
    host: String,
    widget: CloudflareWidgetBounds?,
    challengePage: Boolean,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val landscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp

    val widgetHeight = widget?.let { (it.height + WIDGET_PADDING_DP).dp }
    val fitToWidget = widgetHeight != null && !expanded

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = when {
                expanded ->
                    Modifier
                        .fillMaxSize()
                        .safeDrawingPadding()
                fitToWidget ->
                    Modifier
                        .safeDrawingPadding()
                        .padding(horizontal = 16.dp, vertical = if (landscape) 8.dp else 24.dp)
                        .fillMaxWidth()
                else ->
                    Modifier
                        .safeDrawingPadding()
                        .padding(horizontal = 16.dp, vertical = if (landscape) 8.dp else 24.dp)
                        .fillMaxWidth()
                        .fillMaxHeight(if (landscape) 1f else 0.75f)
            },
            shape = if (expanded) MaterialTheme.shapes.extraSmall else MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .padding(top = 16.dp, start = 16.dp, end = 16.dp, bottom = 8.dp)
                    .then(if (expanded) Modifier.safeDrawingPadding() else Modifier),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        text = stringResource(KMR.strings.cloudflare_verification_title),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
                    )
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(
                            text = stringResource(
                                if (expanded) {
                                    KMR.strings.cloudflare_challenge_collapse
                                } else {
                                    KMR.strings.cloudflare_challenge_expand
                                },
                            ),
                        )
                    }
                }
                Text(
                    text = stringResource(KMR.strings.cloudflare_verification_subtitle, host),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                )

                val showPage = CloudflareChallengePopupPolicy.shouldShowPage(
                    hasWidget = widget != null,
                    challengePage = challengePage,
                    expanded = expanded,
                )
                val webViewModifier = if (widgetHeight != null && !expanded) {
                    Modifier.fillMaxWidth().height(widgetHeight)
                } else {
                    Modifier.fillMaxSize()
                }

                Box(
                    modifier = if (fitToWidget) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    // Keep the WebView attached and laid out while it is hidden: challenge scripts
                    // cannot discover or size the captcha in a detached view. INVISIBLE also blocks
                    // drawing and touches, so an unresolved image/page cannot leak into the popup.
                    AndroidView(
                        factory = {
                            (webView.parent as? ViewGroup)?.removeView(webView)
                            webView.apply {
                                visibility = if (showPage) View.VISIBLE else View.INVISIBLE
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                            }
                        },
                        update = { view ->
                            view.visibility = if (showPage) View.VISIBLE else View.INVISIBLE
                            widget?.let { bounds ->
                                view.evaluateJavascript("window.scrollTo(0, ${bounds.top.toInt()})", null)
                            }
                        },
                        onRelease = { (it.parent as? ViewGroup)?.removeView(it) },
                        modifier = webViewModifier,
                    )
                    if (!showPage) {
                        CircularProgressIndicator()
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onCancel) {
                        Text(text = stringResource(MR.strings.action_cancel))
                    }
                    TextButton(onClick = onRetry) {
                        Text(text = stringResource(MR.strings.action_retry))
                    }
                }
            }
        }
    }
}

private const val WIDGET_PADDING_DP = 8
// AK <--
