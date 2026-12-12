package eu.kanade.tachiyomi.akatsuki

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.jsonArray
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes

/**
 * Akatsuki: Cloudflare challenges that the server could not solve with FlareSolverr.
 *
 * Two ways in:
 * - a request the app is making while on screen gets the challenge screen right away and is retried once solved;
 * - challenges hit by the server on its own (library downloads) are polled from the server: the screen opens
 *   straight away while the app is on screen, otherwise a notification opens it.
 */
object AkatsukiChallenge {
    private const val CHANNEL_ID = "akatsuki_challenges"
    private const val TIMEOUT_MS = 5 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessions = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private var pollJob: Job? = null
    private lateinit var appContext: Context

    private val notifiedHosts = ConcurrentHashMap.newKeySet<String>()

    /** When the screen was last closed unsolved, per host: a library refresh must not reopen it for every manga. */
    private val cancelledAt = ConcurrentHashMap<String, Long>()
    private const val CANCEL_COOLDOWN_MS = 60_000L

    /** A check found by polling is not opened again for this long after the screen was closed unsolved. */
    private const val POLL_COOLDOWN_MS = 30 * 60_000L

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Shows the challenge screen if the app is on screen and waits for it. False when it could not be solved. */
    suspend fun solveInForeground(url: String, host: String): Boolean {
        if (!::appContext.isInitialized || !CloudflareChallenge.isAppInForeground()) {
            notify(url, host)
            return false
        }
        val lastCancel = cancelledAt[host]
        if (lastCancel != null && System.currentTimeMillis() - lastCancel < CANCEL_COOLDOWN_MS) return false
        var created = false
        val session = sessions.computeIfAbsent(host) {
            created = true
            CompletableDeferred()
        }
        if (created) {
            withContext(Dispatchers.Main) {
                appContext.startActivity(ServerChallengeActivity.newIntent(appContext, url, host))
            }
        }
        return withTimeoutOrNull(TIMEOUT_MS) { session.await() } == true
    }

    /** Called by the challenge screen when it closes. */
    fun finish(host: String, solved: Boolean) {
        sessions.remove(host)?.complete(solved)
        if (!solved) cancelledAt[host] = System.currentTimeMillis()
        if (solved) {
            cancelledAt.remove(host)
            notifiedHosts.remove(host)
            if (::appContext.isInitialized) NotificationManagerCompat.from(appContext).cancel(notificationId(host))
        }
    }

    /** Polls the server's pending challenges while the app runs. */
    fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (true) {
                if (AkatsukiPreferences.isConfigured) {
                    try {
                        val data = AkatsukiClient.query("{ akatsukiPendingChallenges { host url since failures } }")
                        val pending = data["akatsukiPendingChallenges"]?.jsonArray.orEmpty()
                            .map { AkatsukiClient.json.decodeFromJsonElement(PendingChallengeDto.serializer(), it) }
                        pending.forEach { challenge ->
                            notify(challenge.url, challenge.host)
                            // A notification is easy to miss (or not allowed): open the screen while the app is used
                            val lastCancel = cancelledAt[challenge.host]
                            val cooledDown = lastCancel == null || System.currentTimeMillis() - lastCancel > POLL_COOLDOWN_MS
                            if (cooledDown && CloudflareChallenge.isAppInForeground()) {
                                launch { solveInForeground(challenge.url, challenge.host) }
                            }
                        }
                        // Hosts no longer pending were solved elsewhere (web UI, another phone).
                        (notifiedHosts - pending.map { it.host }.toSet()).forEach { finish(it, true) }
                    } catch (_: AkatsukiCloudflareException) {
                        // A challenge raised by this very query is already handled.
                    } catch (e: Exception) {
                        logcat(throwable = e) { "Akatsuki: could not read pending challenges" }
                    }
                }
                delay(1.minutes)
            }
        }
    }

    private fun notificationId(host: String) = 0x4B5A0000 or (host.hashCode() and 0xFFFF)

    private fun notify(url: String, host: String) {
        if (!::appContext.isInitialized || !notifiedHosts.add(host)) return
        val context = appContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Akatsuki server challenges", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val intent = PendingIntent.getActivity(
            context,
            notificationId(host),
            ServerChallengeActivity.newIntent(context, url, host),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_warning_white_24dp)
            .setContentTitle("Cloudflare check needed")
            .setContentText("Your server needs you to solve a check for $host")
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(notificationId(host), notification)
    }
}
