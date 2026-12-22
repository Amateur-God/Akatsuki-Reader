package eu.kanade.tachiyomi.network.interceptor

import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

/**
 * The User-Agent each host's Cloudflare clearance was earned with, when that is not the one the host's requests carry
 * themselves: FlareSolverr's browser, or the stock one of the WebView fallback after FlareSolverr failed. Cloudflare
 * ties `cf_clearance` to it, so requests to the host are sent with it while that clearance lasts. Each site keeps its
 * own, so a FlareSolverr solve for one site and a WebView solve for another do not take the User-Agent from each other.
 *
 * Akatsuki. One instance for every [CloudflareInterceptor] ([shared]): NetworkHelper builds one per client, and a
 * clearance holds for all of them.
 */
internal class ClearedUserAgents {

    private val byHost = ConcurrentHashMap<String, String>()

    /**
     * [request] as it goes to the network: with its host's pinned User-Agent, if any. Always pass the caller's own
     * request, never one this returned, so a pin that was dropped meanwhile is dropped here too.
     */
    fun apply(request: Request): Request {
        val userAgent = byHost[request.url.host] ?: return request
        if (request.header("User-Agent") == userAgent) return request
        return request.newBuilder().header("User-Agent", userAgent).build()
    }

    /** The host's clearance is being replaced: whatever it was earned with no longer matters. */
    fun forget(host: String) {
        byHost.remove(host)
    }

    /**
     * A challenge for [own], the caller's own request, was solved by sending [solvedWith]. Its User-Agent is pinned
     * when it differs from the one [own] carries; a clearance earned with the request's own needs no pin.
     */
    fun solved(own: Request, solvedWith: Request) {
        val host = own.url.host
        val userAgent = solvedWith.header("User-Agent")
        if (userAgent == null || userAgent == own.header("User-Agent")) byHost.remove(host) else byHost[host] = userAgent
    }

    companion object {
        val shared = ClearedUserAgents()
    }
}
