package eu.kanade.tachiyomi.akatsuki

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.util.system.WebViewUtil
import eu.kanade.tachiyomi.util.system.setDefaultSettings
import eu.kanade.tachiyomi.util.view.setComposeContent
import kotlinx.coroutines.delay
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withUIContext
import java.net.URLEncoder

/**
 * The server's web view page. It lives under the API (`/api/v1/webview`); a bare `/webview` falls through to the
 * web UI, which just shows the library. The page reads the site to open from the fragment.
 */
fun challengePageUrl(server: String, url: String): String =
    server.trimEnd('/') + "/api/v1/webview#" + URLEncoder.encode(url, Charsets.UTF_8.name()).replace("+", "%20")

/**
 * Akatsuki: solve a Cloudflare challenge in the server's own browser.
 *
 * FlareSolverr on the server could not get past the check, so a human has to. The page shown here is the server's
 * built-in web view (`/webview`): the site runs in the server's Chromium and is streamed to this screen, taps and
 * keys are sent back. The clearance cookie therefore belongs to the server's IP and User-Agent, which is what the
 * server needs to keep using the source. The screen closes itself once the server reports the clearance.
 */
class ServerChallengeActivity : BaseActivity() {

    private var webView: WebView? = null
    private var reported = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val url = intent.getStringExtra(EXTRA_URL)
        val host = intent.getStringExtra(EXTRA_HOST).orEmpty()
        val server = AkatsukiPreferences.serverUrl
        if (url.isNullOrBlank() || server.isBlank() || !WebViewUtil.supportsWebView(this)) {
            report(false)
            finish()
            return
        }

        // The server's web view reads its login from this cookie (UI_LOGIN mode).
        AkatsukiPreferences.accessToken?.let { token ->
            CookieManager.getInstance().setCookie(server, "suwayomi-server-token=$token; path=/")
        }

        val page = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setDefaultSettings()
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, h: String, realm: String) {
                    val user = AkatsukiPreferences.username
                    if (user.isNotBlank()) handler.proceed(user, AkatsukiPreferences.password) else handler.cancel()
                }
            }
            loadUrl(challengePageUrl(server, url))
        }
        webView = page

        setComposeContent {
            BackHandler { cancel() }
            Surface(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Cloudflare check for $host", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Runs on your Akatsuki server. Complete the check; this closes by itself.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(onClick = { cancel() }) { Text("Cancel") }
                    }
                    AndroidView(factory = { page }, modifier = Modifier.fillMaxSize())
                }
            }
        }

        lifecycleScope.launchIO {
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                delay(POLL_INTERVAL_MS)
                val solved = runCatching {
                    AkatsukiClient.query(
                        "query(\$url: String!) { akatsukiCloudflareSolved(url: \$url) }",
                        buildJsonObject { put("url", url) },
                    )["akatsukiCloudflareSolved"]?.jsonPrimitive?.booleanOrNull
                }.getOrNull() == true
                if (solved) {
                    runCatching {
                        AkatsukiClient.query(
                            "mutation(\$host: String!) { akatsukiChallengeSolved(host: \$host) }",
                            buildJsonObject { put("host", host) },
                        )
                    }
                    report(true)
                    withUIContext { finish() }
                    return@launchIO
                }
            }
            report(false)
            withUIContext { finish() }
        }
    }

    private fun cancel() {
        report(false)
        finish()
    }

    private fun report(solved: Boolean) {
        if (reported) return
        reported = true
        AkatsukiChallenge.finish(intent.getStringExtra(EXTRA_HOST).orEmpty(), solved)
    }

    override fun onDestroy() {
        report(false)
        webView?.destroy()
        webView = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "akatsuki_challenge_url"
        const val EXTRA_HOST = "akatsuki_challenge_host"
        private const val TIMEOUT_MS = 5 * 60_000L
        private const val POLL_INTERVAL_MS = 2_000L

        fun newIntent(context: Context, url: String, host: String): Intent =
            Intent(context, ServerChallengeActivity::class.java)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_HOST, host)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
