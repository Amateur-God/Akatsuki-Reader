package eu.kanade.tachiyomi.network.interceptor

import android.content.Context
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import eu.kanade.tachiyomi.network.AndroidCookieJar
import eu.kanade.tachiyomi.network.NetworkPreferences
import eu.kanade.tachiyomi.util.system.isOutdated
import eu.kanade.tachiyomi.util.system.toWebViewHeaders
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

class CloudflareInterceptor(
    private val context: Context,
    private val cookieManager: AndroidCookieJar,
    defaultUserAgentProvider: () -> String,
    // AK --> FlareSolverr and the visible challenge popup
    private val preferences: NetworkPreferences,
    // A provider rather than a value: NetworkHelper builds this interceptor and FlareSolverr needs NetworkHelper.
    private val flareSolverrProvider: () -> FlareSolverr,
    // AK <--
) : WebViewInterceptor(context, defaultUserAgentProvider) {

    private val executor = ContextCompat.getMainExecutor(context)

    // Requests to a host share its lock while a challenge is solved under it alone, so concurrent requests wait for
    // one WebView instead of each opening their own
    private val hostLocks = ConcurrentHashMap<String, ReentrantReadWriteLock>()

    // KMK -->
    // How many times a challenge was solved, or failed, for each host. Only changed under the host's write lock.
    private val solveAttempts = ConcurrentHashMap<String, Int>()
    // KMK <--

    // AK -->
    private val clearedUserAgents = ClearedUserAgents.shared
    // AK <--

    private val listenerScript = """
        addEventListener("message", ({data}) => {
            if (data?.source === "cloudflare-challenge") {
                mihon?.postMessage(data.event);
            }
        })
    """.trimIndent()

    override fun shouldIntercept(response: Response): Boolean {
        // Check if Cloudflare anti-bot is on
        // Checking the cf-mitigated header is the official way to detect a Cloudflare challenge:
        // https://developers.cloudflare.com/cloudflare-challenges/challenge-types/challenge-pages/detect-response/
        return response.header("cf-mitigated") == "challenge" && response.header("Server") in SERVER_CHECK
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        // AK -->
        val callDeadline = callDeadline(chain)
        // The caller's own request, which a solve starts from; what goes to the network carries the host's pin
        val request = chain.request()
        val pinned = clearedUserAgents.apply(request)
        // AK <--
        val lock = hostLocks.computeIfAbsent(request.url.host) { ReentrantReadWriteLock() }

        // KMK -->
        val host = request.url.host
        val (response, clearance, attempt) = lock.read {
            val response = chain.proceed(pinned) // AK
            if (!shouldIntercept(response)) return response
            Triple(response, clearance(request.url), solveAttempts[host])
        }
        // KMK <--

        // AK -->
        var retry = request
        // AK <--
        // write releases the read hold of a request made from within another to the same host, like an extension
        // refreshing a token, which would otherwise wait on itself
        lock.write {
            // Another request may have solved the challenge while this one waited
            if (isCleared(request.url, clearance)) {
                response.close()
                // AK -->
                // The solve may have pinned another User-Agent for the host, or dropped one
                retry = clearedUserAgents.apply(request)
                // AK <--
            } else {
                // KMK -->
                // Another request tried to solve it while this one waited and failed, so opening another WebView for
                // the same challenge would only fail again after keeping every request to the host waiting
                if (solveAttempts[host] != attempt) {
                    response.close()
                    throw IOException(context.stringResource(MR.strings.information_cloudflare_bypass_failure))
                }
                // KMK <--
                // AK --> FlareSolverr does not need a WebView; the WebView fallback checks for one itself
                if (!preferences.enableFlareSolverr.get() && !prepareWebView()) return response
                // AK <--
                // KMK -->
                try {
                    // AK -->
                    retry = solve(request, response, clearance, callDeadline)
                    // AK <--
                } finally {
                    solveAttempts.merge(host, 1, Int::plus)
                }
                // KMK <--
            }
        }

        // AK -->
        return proceedAfterSolve(chain, retry)
        // AK <--
    }

    override fun intercept(chain: Interceptor.Chain, request: Request, response: Response): Response {
        // AK -->
        return proceedAfterSolve(chain, solve(request, response, clearance(request.url), callDeadline(chain)))
        // AK <--
    }

    // AK -->
    /**
     * When the call's timeout runs out, in [System.nanoTime] terms, or null when it has none. OkHttp starts that
     * clock before the interceptors run, so this is a little late; [RETRY_RESERVE_MS] covers the difference.
     */
    private fun callDeadline(chain: Interceptor.Chain): Long? {
        val timeout = chain.call().timeout().timeoutNanos()
        return if (timeout > 0) System.nanoTime() + timeout else null
    }

    /**
     * A request that goes through after a solve proves the clearance works, so the host may get a new popup at once
     * instead of after the cooldown.
     */
    private fun proceedAfterSolve(chain: Interceptor.Chain, request: Request): Response {
        val response = chain.proceed(request)
        if (!shouldIntercept(response)) CloudflareChallenge.markHealthy(request.url.host)
        return response
    }

    // AK <--

    private fun clearance(url: HttpUrl): String? {
        return cookieManager.get(url).firstOrNull { it.name == "cf_clearance" }?.value
    }

    private fun isCleared(url: HttpUrl, previousClearance: String?): Boolean {
        val clearance = clearance(url)
        return !clearance.isNullOrBlank() && clearance != previousClearance
    }

    // AK --> returns the request to retry, and shares [callDeadline] between FlareSolverr and the popup
    /** Returns the request to retry: FlareSolverr's solve has to be retried with FlareSolverr's User-Agent. */
    private fun solve(request: Request, response: Response, clearance: String?, callDeadline: Long?): Request {
        // AK <--
        try {
            response.close()
            // AK --> FlareSolverr first; when it fails, the WebView under the app's own User-Agent
            val host = request.url.host
            val popupAvailable = CloudflareChallenge.popupAvailable(host, preferences.showCloudflareSolvePopup.get())
            var invisibleWebView = true
            val webViewRequest = if (preferences.enableFlareSolverr.get()) {
                val timeoutMs = flareSolverrTimeoutMs(remainingMs(callDeadline), popupAvailable)
                when (val outcome = resolveWithFlareSolverr(request, clearance, timeoutMs)) {
                    is FlareSolverrOutcome.Solved -> {
                        clearedUserAgents.solved(own = request, solvedWith = outcome.request)
                        return outcome.request
                    }
                    // Unreachable: nothing needs its User-Agent now, whether or not a WebView can retry
                    FlareSolverrOutcome.Unavailable -> giveBackUserAgent()
                    // It works, but not on this site: the User-Agent it lent stays, other sites' clearances need it
                    FlareSolverrOutcome.Failed -> Unit
                }
                if (!prepareWebView()) throw CloudflareBypassException()
                // FlareSolverr already tried the automatic solve. Where a popup can be shown, it gets the time the
                // invisible WebView would take; it solves an automatic challenge by itself all the same.
                invisibleWebView = !popupAvailable
                withStockUserAgent(request)
            } else {
                request
            }
            cookieManager.remove(request.url, COOKIE_NAMES, 0)
            // The clearance a pin belonged to is gone, and this solve uses [webViewRequest]'s own User-Agent
            clearedUserAgents.forget(host)
            CloudflareBypassStatus.track(host, CloudflareBypassStatus.Method.WEBVIEW) {
                val solvedInPopup = !invisibleWebView && solveInVisibleChallenge(
                    challengeUrl = challengeUrl(webViewRequest),
                    headers = webViewRequest.headers.toWebViewHeaders(),
                    previousClearance = clearance,
                    callDeadline = callDeadline,
                )
                if (!solvedInPopup) resolveWithWebView(webViewRequest, clearance, callDeadline)
            }
            clearedUserAgents.solved(own = request, solvedWith = webViewRequest)
            return webViewRequest
            // AK <--
        }
        // Because OkHttp's enqueue only handles IOExceptions, wrap the exception so that
        // we don't crash the entire app
        catch (e: CloudflareBypassException) {
            throw IOException(
                // AK: keep a specific reason, such as a popup that was just tried for this site
                e.message ?: context.stringResource(MR.strings.information_cloudflare_bypass_failure),
                e,
            )
        } catch (e: Exception) {
            throw IOException(e)
        }
    }

    // AK -->
    private sealed interface FlareSolverrOutcome {
        data class Solved(val request: Request) : FlareSolverrOutcome

        /** FlareSolverr answered, but did not solve this site's challenge. */
        data object Failed : FlareSolverrOutcome

        /** FlareSolverr could not be reached. */
        data object Unavailable : FlareSolverrOutcome
    }

    private fun resolveWithFlareSolverr(request: Request, clearance: String?, timeoutMs: Int): FlareSolverrOutcome {
        val previousUserAgent = preferences.defaultUserAgent().get()
        val outcome = try {
            CloudflareBypassStatus.track(request.url.host, CloudflareBypassStatus.Method.FLARESOLVERR) {
                FlareSolverrOutcome.Solved(runBlocking { flareSolverrProvider().resolve(request, clearance, timeoutMs) })
            }
        } catch (e: FlareSolverrUnavailableException) {
            logcat(LogPriority.WARN, e) { "FlareSolverr unreachable, falling back to WebView" }
            FlareSolverrOutcome.Unavailable
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "FlareSolverr failed, falling back to WebView" }
            FlareSolverrOutcome.Failed
        }
        if (outcome is FlareSolverrOutcome.Solved && preferences.defaultUserAgent().get() != previousUserAgent) {
            executor.execute { context.toast(KMR.strings.flare_solver_user_agent_updated, Toast.LENGTH_LONG) }
        }
        return outcome
    }

    private fun remainingMs(callDeadline: Long?): Long? = callDeadline?.let { (it - System.nanoTime()) / 1_000_000 }

    /** FlareSolverr can no longer be reached: the User-Agent setting it borrowed goes back to the user's own. */
    private fun giveBackUserAgent() {
        if (flareSolverrProvider().restoreUserAgent()) {
            executor.execute { context.toast(KMR.strings.flare_solver_user_agent_reset, Toast.LENGTH_LONG) }
        }
    }

    /**
     * The WebView fallback after FlareSolverr failed. FlareSolverr's desktop User-Agent makes the WebView challenge
     * fail, so this retry uses the app's stock one.
     */
    private fun withStockUserAgent(request: Request): Request {
        return request.newBuilder().header("User-Agent", preferences.defaultUserAgent().defaultValue()).build()
    }
    // AK <--

    // AK -->
    /**
     * A WebView can only load a page with GET, and loading the url of another method usually reaches an endpoint that
     * answers GET without a challenge to solve. The clearance covers the whole site, so it's earned on the site's root
     * page instead.
     */
    private fun challengeUrl(request: Request): String {
        return if (request.method == "GET") {
            request.url.toString()
        } else {
            request.url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()
        }
    }
    // AK <--

    private fun resolveWithWebView(
        originalRequest: Request,
        originalClearance: String?,
        // AK -->
        callDeadline: Long?,
        // AK <--
    ) {
        // We need to lock this thread until the WebView finds the challenge solution url, because
        // OkHttp doesn't support asynchronous interceptors.
        val latch = CountDownLatch(1)

        var webview: WebView? = null
        var listenerScriptHandler: ScriptHandler? = null
        val useIsolatedWorld = WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)

        var challengeFound = false
        var cloudflareBypassed = false
        var challengeFailed = false
        var isWebViewOutdated = false
        var isRenderProcessGone = false

        val origRequestUrl = originalRequest.url.toString()
        // AK: moved to challengeUrl(), shared with the popup
        val challengeUrl = challengeUrl(originalRequest)
        val headers = originalRequest.headers.toWebViewHeaders()

        executor.execute {
            webview = createWebView(originalRequest)

            fun onChallengeEvent(event: String) {
                when (event) {
                    // The challenge cannot be solved non-interactively, abort.
                    "interactiveBegin" -> latch.countDown()
                    "fail" -> {
                        challengeFailed = true
                        latch.countDown()
                    }
                }
            }

            if (useIsolatedWorld) {
                // An isolated world keeps the bridge out of the page's reach
                val world = WebViewCompat.getExecutionWorld(webview, "mihon")
                val origins = setOf(originalRequest.url.origin())
                WebViewCompat.addWebMessageListener(webview, "mihon", origins, world) { _, message, _, isMainFrame, _ ->
                    if (isMainFrame) message.data?.let(::onChallengeEvent)
                }
                listenerScriptHandler = WebViewCompat.addJavaScriptOnEvent(
                    webview,
                    listenerScript,
                    WebViewCompat.INJECTION_EVENT_DOCUMENT_START,
                    origins,
                    world,
                )
            } else {
                webview.addJavascriptInterface(
                    object {
                        @Suppress("unused")
                        @JavascriptInterface
                        fun postMessage(event: String) {
                            // KMK -->
                            // WebView calls this on its JavaBridge thread: handle the event on the main thread, as
                            // the isolated-world listener does, so onPageFinished sees what it sets
                            executor.execute { onChallengeEvent(event) }
                            // KMK <--
                        }
                    },
                    "mihon",
                )
            }

            webview.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    if (!challengeFailed && isCleared(originalRequest.url, originalClearance)) {
                        cloudflareBypassed = true
                        latch.countDown()
                    }

                    if (url == challengeUrl) {
                        if (!challengeFound) {
                            // The first request didn't return the challenge, abort.
                            latch.countDown()
                        } else if (!useIsolatedWorld) {
                            view.evaluateJavascript(listenerScript, null)
                        }
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?,
                ) {
                    if (request?.isForMainFrame == true) {
                        if (errorResponse?.responseHeaders["cf-mitigated"] == "challenge") {
                            // Found the Cloudflare challenge page.
                            challengeFound = true
                        } else {
                            // Unlock thread, the challenge wasn't found.
                            latch.countDown()
                        }
                    }
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    // Not handling it kills the app, failing the bypass is enough
                    logcat(LogPriority.ERROR) {
                        "WebView renderer gone during Cloudflare bypass: crashed=${detail.didCrash()}, " +
                            "priority=${detail.rendererPriorityAtExit()}, url=$origRequestUrl"
                    }
                    isRenderProcessGone = true
                    latch.countDown()
                    return true
                }
            }

            webview.loadUrl(challengeUrl, headers)
        }

        latch.awaitFor30Seconds()

        executor.execute {
            // Only destroy can be called on a WebView whose renderer is gone
            if (!cloudflareBypassed && !isRenderProcessGone) {
                isWebViewOutdated = webview?.isOutdated() == true
            }

            webview?.run {
                if (!isRenderProcessGone) {
                    if (useIsolatedWorld) {
                        WebViewCompat.removeWebMessageListener(
                            this,
                            WebViewCompat.getExecutionWorld(this, "mihon"),
                            "mihon",
                        )
                    } else {
                        removeJavascriptInterface("mihon")
                    }
                    listenerScriptHandler?.remove()
                    stopLoading()
                }
                destroy()
            }
        }

        // AK --> The challenge needs a person (or took too long): while the user is looking at the app, show it to them
        if (!cloudflareBypassed && challengeFound && !isRenderProcessGone &&
            solveInVisibleChallenge(challengeUrl, headers, originalClearance, callDeadline)
        ) {
            return
        }
        // AK <--

        // Throw exception if we failed to bypass Cloudflare
        if (!cloudflareBypassed) {
            // A clearance from a failed challenge would only be rejected again
            cookieManager.remove(originalRequest.url, COOKIE_NAMES, 0)
            // Prompt user to update WebView if it seems too outdated
            if (isWebViewOutdated) {
                context.toast(MR.strings.information_webview_outdated, Toast.LENGTH_LONG)
            }

            throw CloudflareBypassException()
        }
    }

    // AK -->
    /**
     * Parks this request on the visible challenge screen while the user solves it. The wait is bounded by what is
     * left of the request's call timeout ([visibleChallengeWaitMs]), so a solve the popup reports in time always
     * reaches the request that opened it, and the popup closes itself when that time is up.
     *
     * Returns false when no screen can be shown (app in the background, popups turned off, or too little of the call
     * timeout left for a person to answer), so the caller fails as before. A popup the user closed without solving
     * fails the request, and so does a site whose popup was just shown and did not help, instead of opening the same
     * popup for every page of a chapter.
     */
    private fun solveInVisibleChallenge(
        challengeUrl: String,
        headers: Map<String, String>,
        previousClearance: String?,
        callDeadline: Long?,
    ): Boolean {
        val waitMs = visibleChallengeWaitMs(remainingMs(callDeadline)) ?: return false
        val registration = CloudflareChallenge.request(
            url = challengeUrl,
            headers = headers,
            popupEnabled = preferences.showCloudflareSolvePopup.get(),
            previousClearance = previousClearance,
            deadlineMillis = System.currentTimeMillis() + waitMs,
        )
        return when (registration) {
            is CloudflareChallenge.Registration.Session -> {
                val session = registration.session
                // A request that joined a popup opened by another one waits no longer than that popup stays open
                val sessionWaitMs = minOf(waitMs, session.deadlineMillis - System.currentTimeMillis())
                val solved = runBlocking {
                    withTimeoutOrNull(sessionWaitMs.coerceAtLeast(0)) { session.result.await() }
                }
                // A popup no screen ever picked up would otherwise stay pending, and every later challenge for the
                // host would join it and wait for nothing
                if (solved == null) CloudflareChallenge.abandonIfUnclaimed(session)
                // A popup counts as solved on a new clearance or on a page that loaded cleanly, because Cloudflare
                // does not always hand out a new clearance; the retry that follows is the real test.
                if (solved != true) throw CloudflareBypassException()
                true
            }
            CloudflareChallenge.Registration.Blocked -> throw CloudflareBypassException(
                context.stringResource(KMR.strings.cloudflare_challenge_recently_attempted),
            )
            CloudflareChallenge.Registration.Invisible -> false
        }
    }
    // AK <--
}

// AK -->
// The longest a request waits on the visible challenge popup: long enough for a person to tick a checkbox, short
// enough that a forgotten popup does not hang a download.
internal const val VISIBLE_CHALLENGE_TIMEOUT_MS = 120_000L

// Left of the call timeout for the retry after the popup, and for the time OkHttp counted before this interceptor ran
internal const val RETRY_RESERVE_MS = 15_000L

// Less than this is too short for a person to answer the popup, so it is not shown
internal const val MIN_VISIBLE_CHALLENGE_MS = 10_000L

// What FlareSolverr leaves of the call timeout for the popup, when one can be shown
internal const val POPUP_SHARE_MS = 45_000L

// Beyond FlareSolverr's own limit: the HTTP round trip and starting its browser. FlareSolverr's call is cut off there.
internal const val FLARESOLVERR_OVERHEAD_MS = 10_000L

// Less than this and FlareSolverr can hardly solve anything
internal const val MIN_FLARESOLVERR_TIMEOUT_MS = 10_000L

/**
 * How long FlareSolverr may work on a challenge, given [remainingCallMs] of the call timeout (null for none). When
 * [popupAvailable], it leaves [POPUP_SHARE_MS] for a person to answer the popup in case it fails; otherwise it gets
 * FlareSolverr's default.
 */
internal fun flareSolverrTimeoutMs(remainingCallMs: Long?, popupAvailable: Boolean): Int {
    val max = FlareSolverr.MAX_TIMEOUT_MS.toLong()
    if (remainingCallMs == null || !popupAvailable) return max.toInt()
    val share = remainingCallMs - RETRY_RESERVE_MS - POPUP_SHARE_MS - FLARESOLVERR_OVERHEAD_MS
    return share.coerceIn(MIN_FLARESOLVERR_TIMEOUT_MS, max).toInt()
}

/**
 * How long the visible popup may keep a request waiting, given [remainingCallMs] of its call timeout (null for none),
 * or null when too little is left to show it. Never past the call timeout: a solve after that would only reach a
 * request OkHttp has already failed.
 */
internal fun visibleChallengeWaitMs(remainingCallMs: Long?): Long? {
    if (remainingCallMs == null) return VISIBLE_CHALLENGE_TIMEOUT_MS
    val waitMs = minOf(VISIBLE_CHALLENGE_TIMEOUT_MS, remainingCallMs - RETRY_RESERVE_MS)
    return waitMs.takeIf { it >= MIN_VISIBLE_CHALLENGE_MS }
}
// AK <--

// An origin rule without a port only matches the scheme's default one
private fun HttpUrl.origin(): String {
    return if (port == HttpUrl.defaultPort(scheme)) "$scheme://$host" else "$scheme://$host:$port"
}

private val SERVER_CHECK = arrayOf("cloudflare-nginx", "cloudflare")
// AK: internal, shared with FlareSolverr.kt
internal val COOKIE_NAMES = listOf("cf_clearance")

// AK: internal with a message, shared with FlareSolverr.kt
internal class CloudflareBypassException(message: String? = null) : Exception(message)
