package eu.kanade.tachiyomi.ui.webview

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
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
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallengeWidgetScript
import eu.kanade.tachiyomi.network.interceptor.CloudflareWidgetBounds
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.util.system.WebViewUtil
import eu.kanade.tachiyomi.util.system.setDefaultSettings
import eu.kanade.tachiyomi.util.view.setComposeContent
import kotlinx.coroutines.delay
import mihon.app.di.globalAppGraph
import okhttp3.HttpUrl.Companion.toHttpUrl
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Visible Cloudflare challenge.
 *
 * The page keeps the original request's user agent, headers and shared cookie jar. Cloudflare ties
 * `cf_clearance` to the user agent, so solving with a different agent would produce clearance this
 * app cannot reuse. Unrelated page content is hidden when the verification widget can be located.
 * Until then the attached WebView stays invisible behind a loading indicator, so an image or other
 * non-challenge response is never presented as a captcha; Expand reveals the page only on request.
 * A changed `cf_clearance` value resumes parked requests; cancelling or destroying the popup fails
 * them rather than silently retrying invisibly.
 *
 * Popup layout, verification-widget discovery, expand/retry controls and cancel semantics were
 * reworked with reference to xkana-shii/komikku `CloudflareChallengeDialog` and
 * `ChallengeWidgetScript`, original author kana-shii (deiimos.mars@gmail.com), Apache-2.0.
 * Future commit trailer: `Co-authored-by: kana-shii <deiimos.mars@gmail.com>`.
 */
class CloudflareChallengeActivity : BaseActivity() {

    private var webView: WebView? = null
    private var challengeWidget by mutableStateOf<CloudflareWidgetBounds?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val session = CloudflareChallenge.current()
        if (session == null || !WebViewUtil.supportsWebView(this)) {
            CloudflareChallenge.finish(false)
            finish()
            return
        }

        val page = WebView(this).apply {
            setDefaultSettings()
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // Empty would make Chromium fall back to its own agent, which does not match the
            // OkHttp one the clearance cookie is issued for.
            session.headers
                .entries
                .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                ?.value
                ?.takeIf { it.isNotBlank() }
                ?.let { settings.userAgentString = it }
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    view.evaluateJavascript(CloudflareChallengeWidgetScript.SOURCE, null)
                }
            }
            addJavascriptInterface(
                object {
                    @Suppress("unused")
                    @JavascriptInterface
                    fun postMessage(event: String) {
                        val bounds = CloudflareWidgetBounds.parse(event) ?: return
                        runOnUiThread { challengeWidget = bounds }
                    }
                },
                "mihon",
            )
            loadUrl(session.url, session.headers)
        }
        webView = page

        setComposeContent {
            CloudflareChallengeContent(
                webView = page,
                host = session.host,
                widget = challengeWidget,
                onCancel = { cancelChallenge() },
                onRetry = { retryChallenge() },
            )
        }

        lifecycleScope.launchIO {
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                if (hasClearance(session.url, session.previousClearance)) {
                    CloudflareChallenge.finish(true)
                    withUIContext { finish() }
                    return@launchIO
                }
                delay(POLL_INTERVAL_MS)
            }
            CloudflareChallenge.finish(false)
            withUIContext { finish() }
        }
    }

    override fun onDestroy() {
        // Back, cancel, timeout, clearance and window destruction all pass through here. No-op when
        // clearance or cancel already resolved the shared request.
        CloudflareChallenge.finish(false)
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
        CloudflareChallenge.finish(false)
        finish()
    }

    private fun retryChallenge() {
        challengeWidget = null
        webView?.reload()
    }

    private fun hasClearance(url: String, previousClearance: String?): Boolean = runCatching {
        val currentClearance = globalAppGraph.networkHelper.cookieJar
            .get(url.toHttpUrl())
            .firstOrNull { it.name == "cf_clearance" }
            ?.value
        CloudflareChallenge.isClearanceUpdated(currentClearance, previousClearance)
    }.getOrDefault(false)

    companion object {
        private const val TIMEOUT_MS = 120_000L
        private const val POLL_INTERVAL_MS = 400L

        fun newIntent(context: Context): Intent {
            return Intent(context, CloudflareChallengeActivity::class.java).apply {
                // Started from an OkHttp thread against the application context.
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
    }
}

// KMK -->
@Composable
private fun CloudflareChallengeContent(
    webView: WebView,
    host: String,
    widget: CloudflareWidgetBounds?,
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
// KMK <--
