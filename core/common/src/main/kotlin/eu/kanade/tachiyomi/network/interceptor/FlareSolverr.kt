package eu.kanade.tachiyomi.network.interceptor

import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.NetworkPreferences
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.network.parseAs
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.util.system.logcat
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Client for the FlareSolverr `/v1` API, used to bypass Cloudflare challenges the in-app WebView
 * solver cannot pass.
 *
 * Akatsuki: ported from jobobby04/TachiyomiSY#1124 by way of Hyoukan. It takes its collaborators as
 * constructor parameters instead of `injectLazy`: [NetworkHelper] builds the one shared instance,
 * because the Cloudflare interceptor it builds needs this and this needs [NetworkHelper].
 */
class FlareSolverr(
    private val network: NetworkHelper,
    private val preferences: NetworkPreferences,
) {
    private val jsonMediaType = "application/json".toMediaType()
    private val mutex = Mutex()
    private val userAgentLoan = FlareSolverrUserAgentLoan(
        userAgentSetting = preferences::defaultUserAgent,
        adopted = preferences.flareSolverrAdoptedUserAgent,
        previous = preferences.flareSolverrPreviousUserAgent,
    )

    /**
     * The shared client minus the Cloudflare interceptor: quick to give up on a dead host, but patient
     * enough to wait out a solve. Derived rather than built fresh so it keeps the app's DoH and proxy
     * configuration.
     */
    private val client: OkHttpClient by lazy {
        network.client.newBuilder()
            .apply { interceptors().removeAll { it is CloudflareInterceptor } }
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(MAX_TIMEOUT_MS + 30_000L, TimeUnit.MILLISECONDS)
            .callTimeout(MAX_TIMEOUT_MS + 60_000L, TimeUnit.MILLISECONDS)
            .build()
    }

    @Serializable
    data class FlareSolverCookie(
        val name: String,
        val value: String,
    )

    @Serializable
    data class FlareSolverRequest(
        val cmd: String,
        val url: String,
        val maxTimeout: Int? = null,
        val session: String? = null,
        @SerialName("session_ttl_minutes")
        val sessionTtlMinutes: Int? = null,
        val cookies: List<FlareSolverCookie>? = null,
        val returnOnlyCookies: Boolean? = null,
    )

    /** [expiry] comes from FlareSolverr v3 and [expires] from v2; both are epoch seconds. */
    @Serializable
    data class FlareSolverSolutionCookie(
        val name: String,
        val value: String,
        val domain: String,
        val path: String = "/",
        val expiry: Long? = null,
        val expires: Double? = null,
        val size: Int? = null,
        val httpOnly: Boolean = false,
        val secure: Boolean = false,
        val session: Boolean? = null,
        val sameSite: String? = null,
    )

    @Serializable
    data class FlareSolverSolution(
        val url: String,
        val status: Int,
        val headers: Map<String, String>? = null,
        val response: String? = null,
        val cookies: List<FlareSolverSolutionCookie> = emptyList(),
        val userAgent: String,
    )

    /** [solution] is absent when [status] is `error`; [message] then carries the reason. */
    @Serializable
    data class FlareSolverResponse(
        val status: String,
        val message: String,
        val solution: FlareSolverSolution? = null,
        val startTimestamp: Long? = null,
        val endTimestamp: Long? = null,
        val version: String? = null,
    )

    fun clearanceCookie(url: HttpUrl): Cookie? {
        return network.cookieJar.get(url).firstOrNull { it.name in COOKIE_NAMES }
    }

    /**
     * Returns FlareSolverr's answer for [url], keeping its error body instead of throwing on HTTP 500 (FlareSolverr's
     * status for a challenge it could not solve).
     *
     * @throws FlareSolverrUnavailableException when FlareSolverr could not be reached, or what answered is not
     * FlareSolverr.
     */
    suspend fun request(
        url: String,
        cookies: List<FlareSolverCookie> = emptyList(),
        maxTimeout: Int = MAX_TIMEOUT_MS,
    ): FlareSolverResponse {
        val body = JSON.encodeToString(
            FlareSolverRequest(
                cmd = "request.get",
                url = url,
                cookies = cookies.takeIf { it.isNotEmpty() },
                returnOnlyCookies = true,
                maxTimeout = maxTimeout,
            ),
        ).toRequestBody(jsonMediaType)
        val post = try {
            POST(url = endpoint(preferences.flareSolverrUrl.get()), body = body)
        } catch (e: IllegalArgumentException) {
            // Not a URL, for example one restored from an old backup
            throw FlareSolverrUnavailableException("The FlareSolverr URL is not valid", e)
        }
        val call = client.newCall(post)
            // A hung FlareSolverr gives up about when a slow solve would, not at the client's longer limits: the same
            // allowance the Cloudflare interceptor plans with
            .also { it.timeout().timeout(maxTimeout + FLARESOLVERR_OVERHEAD_MS, TimeUnit.MILLISECONDS) }
        val response = try {
            call.await()
        } catch (e: IOException) {
            throw FlareSolverrUnavailableException("FlareSolverr could not be reached", e)
        }
        return try {
            with(JSON) { response.parseAs<FlareSolverResponse>() }
        } catch (e: Exception) {
            throw FlareSolverrUnavailableException("No FlareSolverr answer (HTTP ${response.code})", e)
        }
    }

    /**
     * Rebuilds [originalRequest] for a retry, solving only if no other request replaced [oldClearance]
     * (the clearance cookie's value when the request was challenged) meanwhile. FlareSolverr gives up on the
     * challenge after [maxTimeoutMs].
     *
     * @throws FlareSolverrUnavailableException when FlareSolverr could not be reached at all
     * @throws CloudflareBypassException when it answered but did not solve this site's challenge
     */
    suspend fun resolve(
        originalRequest: Request,
        oldClearance: String?,
        maxTimeoutMs: Int = MAX_TIMEOUT_MS,
    ): Request = mutex.withLock {
        val currentClearance = clearanceCookie(originalRequest.url)
        if (currentClearance != null && currentClearance.value != oldClearance) {
            logcat(tag = TAG) { "Reusing the clearance cookie solved by another request for ${originalRequest.url}" }
            return@withLock withUserAgent(originalRequest, preferences.defaultUserAgent().get().trim())
        }
        logcat(tag = TAG) { "Requesting challenge solution for ${originalRequest.url}" }
        val response = request(
            url = originalRequest.url.toString(),
            cookies = network.cookieJar.get(originalRequest.url)
                .filterNot { it.name in COOKIE_NAMES }
                .map { FlareSolverCookie(it.name, it.value) },
            maxTimeout = maxTimeoutMs,
        )
        val solution = response.solution
        if (response.status != "ok" || solution == null) {
            throw CloudflareBypassException("FlareSolverr: ${response.message}")
        }
        if (!isValidUserAgent(solution.userAgent)) {
            throw CloudflareBypassException("FlareSolverr returned an unusable user agent")
        }
        // Only cookies the challenged site could have set itself: a FlareSolverr instance must not plant
        // cookies for other sites through the shared cookie store.
        val cookies = siteCookies(originalRequest.url, solution.cookies)
        if (cookies.none { it.name in COOKIE_NAMES }) {
            throw CloudflareBypassException("FlareSolverr returned no clearance cookie: ${response.message}")
        }

        // The jar is backed by the WebView cookie manager, so the WebView fallback and the popup see these too.
        network.cookieJar.saveFromResponse(originalRequest.url, cookies)

        adoptUserAgent(solution.userAgent)
        withUserAgent(originalRequest, solution.userAgent)
    }

    /**
     * Puts FlareSolverr's User-Agent into the User-Agent setting, because Cloudflare ties the clearance to it.
     * The setting is only borrowed: [restoreUserAgent] gives the previous value back.
     */
    fun adoptUserAgent(userAgent: String) {
        if (userAgentLoan.adopt(userAgent)) {
            logcat(tag = TAG) { "Adopting the FlareSolverr user agent: $userAgent" }
        }
    }

    /**
     * Gives the User-Agent setting back after FlareSolverr failed, unless the user changed it since FlareSolverr
     * borrowed it. Returns whether the setting changed.
     */
    fun restoreUserAgent(): Boolean = userAgentLoan.restore()

    private fun withUserAgent(request: Request, userAgent: String): Request {
        return request.newBuilder().header("User-Agent", userAgent).build()
    }

    companion object {
        private const val TAG = "FlareSolverr"

        /** FlareSolverr's own default: how long it may work on one challenge. */
        const val MAX_TIMEOUT_MS = 60_000

        internal val JSON = Json { ignoreUnknownKeys = true }

        /** True when [userAgent] can be sent as a header, which a value from a FlareSolverr reply has to prove. */
        fun isValidUserAgent(userAgent: String): Boolean {
            if (userAgent.isBlank()) return false
            return try {
                Headers.Builder().add("User-Agent", userAgent)
                true
            } catch (_: IllegalArgumentException) {
                false
            }
        }

        /** The `/v1` endpoint for the configured [url], with or without `/v1` and a trailing slash. */
        internal fun endpoint(url: String): String {
            val base = url.trim().removeSuffix("/")
            return if (base.endsWith("/v1")) base else "$base/v1"
        }

        /**
         * The cookies of [solution] that [url]'s site could have set itself. Parsed the way OkHttp parses a
         * `Set-Cookie` header for [url], so a cookie whose domain does not match the host is dropped.
         */
        internal fun siteCookies(url: HttpUrl, solution: List<FlareSolverSolutionCookie>): List<Cookie> {
            return solution.mapNotNull { Cookie.parse(url, setCookieHeader(it)) }
        }

        /** [cookie] as a `Set-Cookie` header value. */
        internal fun setCookieHeader(cookie: FlareSolverSolutionCookie): String {
            return buildString {
                append("${cookie.name}=${cookie.value}; Domain=${cookie.domain.removePrefix(".")}; Path=${cookie.path}")
                val expiry = cookie.expiry ?: cookie.expires?.toLong()
                if (expiry != null && expiry > 0) {
                    val expires = Instant.ofEpochSecond(expiry)
                        .atZone(ZoneOffset.UTC)
                        .format(DateTimeFormatter.RFC_1123_DATE_TIME)
                    append("; Expires=$expires")
                }
                if (cookie.httpOnly) append("; HttpOnly")
                if (cookie.secure) append("; Secure")
            }
        }
    }
}

/** FlareSolverr could not be reached, as opposed to answering that it could not solve a challenge. */
class FlareSolverrUnavailableException(message: String, cause: Throwable) : IOException(message, cause)

/**
 * FlareSolverr borrowing the User-Agent setting. Cloudflare ties a clearance to the User-Agent it was earned with,
 * so after a FlareSolverr solve every request has to send FlareSolverr's. Once FlareSolverr is unreachable or turned
 * off, nothing needs its desktop User-Agent any more, so the setting goes back to what it was: the user's own custom
 * User-Agent, or unset for the stock one. A User-Agent the user set after FlareSolverr borrowed the setting is theirs
 * and is never touched.
 */
internal class FlareSolverrUserAgentLoan(
    private val userAgentSetting: () -> Preference<String>,
    private val adopted: Preference<String>,
    private val previous: Preference<String>,
) {

    /** Returns whether the setting changed. */
    @Synchronized
    fun adopt(userAgent: String): Boolean {
        val setting = userAgentSetting()
        if (setting.get().trim() == userAgent) return false

        // Still holding the last borrowed value: the user's own is already saved. Anything else is the user's.
        val stillBorrowed = adopted.isSet() && setting.get() == adopted.get()
        if (!stillBorrowed) {
            if (setting.isSet()) previous.set(setting.get()) else previous.delete()
        }
        adopted.set(userAgent)
        setting.set(userAgent)
        return true
    }

    /** Returns whether the setting changed. */
    @Synchronized
    fun restore(): Boolean {
        val setting = userAgentSetting()
        if (!adopted.isSet()) return false

        val stillBorrowed = setting.get() == adopted.get()
        if (stillBorrowed) {
            if (previous.isSet()) setting.set(previous.get()) else setting.delete()
        }
        adopted.delete()
        previous.delete()
        return stillBorrowed
    }
}
