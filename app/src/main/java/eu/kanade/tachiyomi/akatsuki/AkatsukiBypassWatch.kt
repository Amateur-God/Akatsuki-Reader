package eu.kanade.tachiyomi.akatsuki

import eu.kanade.tachiyomi.network.interceptor.CloudflareBypassStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tachiyomi.core.common.util.system.logcat
import kotlin.time.Duration.Companion.milliseconds

/**
 * Akatsuki: shows the app's "Bypassing Cloudflare" banner while the server gets past Cloudflare for it.
 *
 * Only while a server request has been running for a moment (a FlareSolverr bypass takes seconds), the server is
 * asked which sites it is bypassing; the answer feeds [CloudflareBypassStatus], which drives the banner. A server
 * without the query is not asked again.
 */
object AkatsukiBypassWatch {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var inFlight = 0
    private var poller: Job? = null

    @Volatile
    private var unsupported = false

    private val START_DELAY = 1500.milliseconds
    private val POLL_INTERVAL = 2000.milliseconds

    fun begin() {
        if (unsupported) return
        synchronized(lock) {
            inFlight++
            if (poller?.isActive == true) return
            poller = scope.launch { poll() }
        }
    }

    fun end() {
        synchronized(lock) { if (inFlight > 0) inFlight-- }
    }

    private fun busy() = synchronized(lock) { inFlight > 0 }

    private suspend fun poll() {
        try {
            delay(START_DELAY)
            while (busy() && !unsupported) {
                val hosts = try {
                    AkatsukiClient.cloudflareBypasses()
                } catch (e: Exception) {
                    logcat { "Akatsuki: could not read Cloudflare bypasses: ${e.message}" }
                    emptyList()
                }
                if (hosts == null) {
                    unsupported = true
                    break
                }
                CloudflareBypassStatus.setRemote(
                    hosts.map { CloudflareBypassStatus.Bypass(it, CloudflareBypassStatus.Method.FLARESOLVERR) },
                )
                delay(POLL_INTERVAL)
            }
        } finally {
            CloudflareBypassStatus.setRemote(emptyList())
            // A request that began while this poller was finishing gets a fresh one.
            synchronized(lock) {
                if (inFlight > 0 && !unsupported) poller = scope.launch { poll() }
            }
        }
    }
}
