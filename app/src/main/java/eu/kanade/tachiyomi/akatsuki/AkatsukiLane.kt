package eu.kanade.tachiyomi.akatsuki

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Akatsuki: marks work the user is not waiting for (downloads, library updates, the library sync).
 *
 * Its requests to the server say so (the X-Akatsuki-Priority header), so the server puts what the user is waiting
 * for first, and only as many of them run at once as the server says it can take (the X-Akatsuki-Background-Limit
 * response header). Anything without the marker counts as the user waiting, as before.
 */
object AkatsukiBackground : AbstractCoroutineContextElement(AkatsukiBackgroundKey) {
    const val HEADER = "X-Akatsuki-Priority"
    const val VALUE = "background"
    const val LIMIT_HEADER = "X-Akatsuki-Background-Limit"

    suspend fun isActive(): Boolean = currentCoroutineContext()[AkatsukiBackgroundKey] != null
}

/** The key of [AkatsukiBackground]: an object can't be its own key, as it is still null while it is being built. */
object AkatsukiBackgroundKey : CoroutineContext.Key<AkatsukiBackground>

/**
 * How many background requests run at once: as many as the server last said it can take ([update]), never more
 * than [ceiling] so the user's requests always have room. Servers that send no limit get [fallback].
 */
class AkatsukiBackgroundLimiter(
    private val ceiling: Int,
    private val fallback: Int,
) {
    private val limit = MutableStateFlow(fallback.coerceIn(1, ceiling))
    private val inFlight = MutableStateFlow(0)

    val currentLimit: Int get() = limit.value
    val running: Int get() = inFlight.value

    /** The server's limit from a response header; a limit of 0 still lets one request through to ask again. */
    fun update(serverLimit: Int?) {
        if (serverLimit == null) return
        limit.value = serverLimit.coerceIn(1, ceiling)
    }

    suspend fun <T> withSlot(block: suspend () -> T): T {
        while (true) {
            // wakes on either a finished request or a new limit
            combine(limit, inFlight) { max, now -> now < max }.first { it }
            val now = inFlight.value
            if (now < limit.value && inFlight.compareAndSet(now, now + 1)) break
        }
        try {
            return block()
        } finally {
            inFlight.update { it - 1 }
        }
    }

    companion object {
        /**
         * How long to wait before asking again after the server said it is busy: what it asked for ([retryAfter],
         * seconds), a little more each time, with jitter so parked requests don't return all at once. Pure, so
         * it is unit-tested.
         */
        fun backoff(retryAfter: Int?, attempt: Int, random: Random = Random.Default): Duration {
            val base = (retryAfter ?: 2).coerceIn(1, 60).seconds * (attempt + 1)
            return base + random.nextLong(0, 1000).milliseconds
        }

        suspend fun pause(retryAfter: Int?, attempt: Int) = delay(backoff(retryAfter, attempt))
    }
}
