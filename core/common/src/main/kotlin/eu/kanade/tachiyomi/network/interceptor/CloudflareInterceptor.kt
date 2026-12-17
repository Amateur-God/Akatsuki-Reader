package eu.kanade.tachiyomi.network.interceptor

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.content.ContextCompat
import eu.kanade.tachiyomi.network.AndroidCookieJar
import eu.kanade.tachiyomi.network.NetworkPreferences
import eu.kanade.tachiyomi.util.system.isOutdated
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import java.io.IOException
import java.util.concurrent.CountDownLatch

class CloudflareInterceptor(
    private val context: Context,
    private val cookieManager: AndroidCookieJar,
    // KMK --> FlareSolverr support, ported from jobobby04/TachiyomiSY#1124.
    private val preferences: NetworkPreferences,
    defaultUserAgentProvider: () -> String,
    // A provider rather than a value: NetworkHelper builds this interceptor and FlareSolverr needs
    // NetworkHelper, so handing over a factory keeps that from being a construction-time cycle, and it
    // reads the enabled preference per challenge instead of freezing it at build time.
    private val flareSolverrProvider: () -> FlareSolverr,
    // KMK <--
) : WebViewInterceptor(context, defaultUserAgentProvider) {

    private val executor = ContextCompat.getMainExecutor(context)

    override fun shouldIntercept(response: Response): Boolean {
        // Check if Cloudflare anti-bot is on
        if (response.code !in CloudflareChallengeDetection.ERROR_CODES) return false

        val server = response.header("Server")
        val mitigated = response.header("cf-mitigated")
        val body = if (mitigated.equals("challenge", ignoreCase = true) ||
            CloudflareChallengeDetection.isCloudflareServer(server)
        ) {
            response.peekBody(Long.MAX_VALUE).string()
        } else {
            ""
        }

        return CloudflareChallengeDetection.isChallengeResponse(
            code = response.code,
            server = server,
            mitigated = mitigated,
            body = body,
            baseUri = response.request.url.toString(),
        )
    }

    override fun intercept(
        chain: Interceptor.Chain,
        request: Request,
        response: Response,
    ): Response {
        try {
            // KMK --> The clearance this request was challenged with, read before the response is
            // closed. Another request may have solved the site while this one was in flight, and
            // only the comparison tells that apart from a genuinely stale clearance (issue #121).
            val sentClearance = CloudflareClearance.sentClearance(response.request.header("Cookie"))
            response.close()
            val previousClearanceCookie = cookieManager.get(request.url)
                .firstOrNull { it.name == CloudflareClearance.COOKIE_NAME }
            // KMK --> A clearance this request did not send is a newer one: reuse it instead of
            // deleting it and opening a second challenge for the same site. If it does not help
            // either, fall through and solve normally.
            if (CloudflareClearance.shouldReuseStored(previousClearanceCookie?.value, sentClearance)) {
                retryWithStoredClearance(chain, request)?.let { return it }
            }
            // KMK <--
            val previousClearance = previousClearanceCookie?.value
            cookieManager.remove(request.url, COOKIE_NAMES, 0)

            // KMK --> FlareSolverr first, then the WebView. Solved retries carry the solver's own
            // user agent because Cloudflare ties cf_clearance to it.
            if (preferences.enableFlareSolverr.get()) {
                val solved = resolveWithFlareSolverr(request, previousClearanceCookie)
                if (solved != null) return proceedAfterSolve(chain, solved)
                return proceedAfterSolve(chain, resolveWithStockUserAgent(request))
            }
            // KMK <--
            CloudflareBypassStatus.track(request.url.host, CloudflareBypassStatus.Method.WEBVIEW) {
                resolveWithWebView(request, previousClearance)
            }

            return proceedAfterSolve(chain, request)
        }
        // Because OkHttp's enqueue only handles IOExceptions, wrap the exception so that
        // we don't crash the entire app
        catch (e: CloudflareBypassException) {
            throw IOException(
                e.message ?: context.stringResource(MR.strings.information_cloudflare_bypass_failure),
                e,
            )
        } catch (e: Exception) {
            throw IOException(e)
        }
    }

    /**
     * Retries the request with the clearance the challenge left behind.
     *
     * When the retry is challenged again the clearance did not help — the site keeps challenging
     * this client — so the request fails with the bypass error instead of handing the reader a
     * challenge page dressed as a manga page. A request that goes through proves the clearance
     * works, and the host is allowed to open a fresh popup the next time it is challenged.
     */
    private fun proceedAfterSolve(chain: Interceptor.Chain, request: Request): Response {
        val retry = chain.proceed(request)
        if (shouldIntercept(retry)) {
            retry.close()
            throw CloudflareBypassException()
        }
        CloudflareChallenge.markHealthy(request.url.host)
        return retry
    }

    // KMK -->
    /**
     * Retries once with the clearance another request stored, without solving anything.
     *
     * Returns null when the site challenges that retry too — the newer clearance did not help, so
     * the caller falls back to the normal solve path. A retry that goes through also proves the
     * host's clearance works, which re-arms its next challenge popup.
     */
    private fun retryWithStoredClearance(chain: Interceptor.Chain, request: Request): Response? {
        val retry = chain.proceed(request)
        if (shouldIntercept(retry)) {
            retry.close()
            return null
        }
        CloudflareChallenge.markHealthy(request.url.host)
        return retry
    }

    /** Returns the request to retry with, or null to fall back to the WebView. */
    private fun resolveWithFlareSolverr(request: Request, oldClearance: Cookie?): Request? {
        val previousUserAgent = preferences.defaultUserAgent().get()
        return try {
            CloudflareBypassStatus.track(request.url.host, CloudflareBypassStatus.Method.FLARESOLVERR) {
                runBlocking { flareSolverrProvider().resolve(request, oldClearance) }
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "FlareSolverr failed, falling back to WebView" }
            null
        }.also { solved ->
            if (solved != null && preferences.defaultUserAgent().get() != previousUserAgent) {
                executor.execute { context.toast(KMR.strings.flare_solver_user_agent_updated, Toast.LENGTH_LONG) }
            }
        }
    }

    /**
     * WebView fallback under the stock user agent: the solver's desktop one makes the challenge fail,
     * so it has to be reset before retrying.
     */
    private fun resolveWithStockUserAgent(request: Request): Request {
        val userAgent = preferences.defaultUserAgent().defaultValue()
        if (preferences.defaultUserAgent().get() != userAgent) {
            preferences.defaultUserAgent().delete()
            executor.execute { context.toast(KMR.strings.flare_solver_user_agent_reset, Toast.LENGTH_LONG) }
        }
        val fallbackRequest = request.newBuilder().header("User-Agent", userAgent).build()
        val previousClearance = cookieManager.get(fallbackRequest.url)
            .firstOrNull { it.name in COOKIE_NAMES }
            ?.value
        cookieManager.remove(fallbackRequest.url, COOKIE_NAMES, 0)
        CloudflareBypassStatus.track(fallbackRequest.url.host, CloudflareBypassStatus.Method.WEBVIEW) {
            resolveWithWebView(fallbackRequest, previousClearance)
        }
        return fallbackRequest
    }
    // KMK <--

    private fun resolveWithWebView(originalRequest: Request, originalClearance: String?) {
        // KMK --> While the user is looking at the app, hand the challenge to the UI instead of
        // solving it in a WebView nobody can see: a challenge that needs a human (a Turnstile
        // checkbox) otherwise just times out after 30s with a failure toast (issue #79).
        if (solveInVisibleChallenge(originalRequest, originalClearance)) return
        // KMK <--

        // We need to lock this thread until the WebView finds the challenge solution url, because
        // OkHttp doesn't support asynchronous interceptors.
        val latch = CountDownLatch(1)

        var webview: WebView? = null

        var challengeFound = false
        var cloudflareBypassed = false
        var isWebViewOutdated = false

        val origRequestUrl = originalRequest.url.toString()
        val headers = parseHeaders(originalRequest.headers)

        executor.execute {
            webview = createWebView(originalRequest)

            webview.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    fun isCloudFlareBypassed(): Boolean {
                        val currentClearance = cookieManager.get(origRequestUrl.toHttpUrl())
                            .firstOrNull { it.name == "cf_clearance" }
                            ?.value
                        return CloudflareChallenge.isClearanceUpdated(currentClearance, originalClearance)
                    }

                    if (isCloudFlareBypassed()) {
                        cloudflareBypassed = true
                        latch.countDown()
                    }

                    if (url == origRequestUrl && !challengeFound) {
                        // The first request didn't return the challenge, abort.
                        latch.countDown()
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?,
                ) {
                    if (request?.isForMainFrame == true) {
                        if (errorResponse?.statusCode in CloudflareChallengeDetection.ERROR_CODES) {
                            // Found the Cloudflare challenge page.
                            challengeFound = true
                        } else {
                            // Unlock thread, the challenge wasn't found.
                            latch.countDown()
                        }
                    }
                }
            }

            webview.loadUrl(origRequestUrl, headers)
        }

        latch.awaitFor30Seconds()

        executor.execute {
            if (!cloudflareBypassed) {
                isWebViewOutdated = webview?.isOutdated() == true
            }

            webview?.run {
                stopLoading()
                destroy()
            }
        }

        // Throw exception if we failed to bypass Cloudflare
        if (!cloudflareBypassed) {
            // Prompt user to update WebView if it seems too outdated
            if (isWebViewOutdated) {
                context.toast(MR.strings.information_webview_outdated, Toast.LENGTH_LONG)
            }

            throw CloudflareBypassException()
        }
    }

    // KMK -->
    /**
     * Parks this request on the visible challenge screen for as long as the user needs (bounded by
     * [VISIBLE_CHALLENGE_TIMEOUT_MS] so a forgotten popup cannot hang the request).
     *
     * Returns false when no screen could be shown — background app, no registered screen — and the
     * invisible WebView path should run as before. A visible challenge the user closed without
     * solving fails the request: silently retrying it in an invisible WebView would ignore what
     * the user just did. A host that was just challenged and did not get through fails right away
     * too, instead of opening the same popup for every page of the chapter (issue #185).
     */
    private fun solveInVisibleChallenge(request: Request, previousClearance: String?): Boolean {
        val registration = CloudflareChallenge.request(
            url = request.url.toString(),
            headers = parseHeaders(request.headers),
            popupEnabled = preferences.showCloudflareSolvePopup.get(),
            previousClearance = previousClearance,
        )

        when (registration) {
            is CloudflareChallenge.Registration.Session -> {
                val solved = runBlocking {
                    withTimeoutOrNull(VISIBLE_CHALLENGE_TIMEOUT_MS) { registration.session.result.await() }
                } == true

                if (!solved) {
                    throw CloudflareBypassException()
                }
                return true
            }

            CloudflareChallenge.Registration.Blocked -> {
                throw CloudflareBypassException(
                    context.stringResource(KMR.strings.cloudflare_challenge_recently_attempted),
                )
            }

            CloudflareChallenge.Registration.Invisible -> return false
        }
    }
    // KMK <--
}

// KMK --> How long a request waits on the visible challenge popup before it gives up. Long enough
// for a person to tick a checkbox, short enough that a forgotten popup does not hang a download.
private const val VISIBLE_CHALLENGE_TIMEOUT_MS = 120_000L

// KMK --> Widened from private so FlareSolverr.kt reads the same constant; a second copy in that
// file's package would be a conflicting declaration and make this file's uses ambiguous.
// KMK <--
internal val COOKIE_NAMES = listOf(CloudflareClearance.COOKIE_NAME)

// KMK --> Shared with FlareSolverr.kt, which reports a failed solve through the same signal.
internal class CloudflareBypassException(message: String? = null) : Exception(message)
// KMK <--
