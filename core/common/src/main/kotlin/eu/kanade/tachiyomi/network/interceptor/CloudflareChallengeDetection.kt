package eu.kanade.tachiyomi.network.interceptor

import org.jsoup.Jsoup

// KMK -->
/** Pure Cloudflare challenge recognition, kept separate from Android WebView handling. */
internal object CloudflareChallengeDetection {

    fun isChallengeResponse(
        code: Int,
        server: String?,
        mitigated: String?,
        body: String,
        baseUri: String,
    ): Boolean {
        if (code !in ERROR_CODES) return false

        // Official Cloudflare challenge-page signal; keep the legacy body checks below for older
        // challenge pages and installations.
        if (mitigated.equals("challenge", ignoreCase = true)) return true
        if (!isCloudflareServer(server)) return false

        val document = Jsoup.parse(body, baseUri)

        // Solve with WebView only on a challenge, not on a geo block or ordinary source 403/503.
        return document.getElementById("challenge-error-title") != null ||
            document.getElementById("challenge-error-text") != null
    }

    fun isCloudflareServer(server: String?): Boolean {
        return server?.lowercase() in SERVER_CHECK
    }

    val ERROR_CODES = listOf(403, 503)
    private val SERVER_CHECK = setOf("cloudflare-nginx", "cloudflare")
}
// KMK <--
