package upscale.native

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Who an inference is for. Reader work is what the person in front of the screen is waiting on;
 * background work is a durable download rewrite that can always finish later.
 */
enum class InferencePriority { READER, BACKGROUND }

/**
 * Serializes native inference. Every backend holds one permit while it runs, because a native
 * session already saturates the device's compute: two at once oversubscribe the CPU/GPU and make
 * both slower, and the Vulkan device is shared.
 *
 * A plain semaphore serves waiters in arrival order, so a reader page that arrives behind a
 * chapter's worth of queued download pages waits for all of them. Download-time upscaling
 * enqueues one page after another for a whole chapter, which is exactly that pattern. This gate
 * exists so background work can never sit ahead of interactive work: a waiting reader is served
 * before any queued background page, while a background inference already running is allowed to
 * finish (native inference cannot be preempted mid-page).
 */
interface InferenceGate {
    suspend fun <T> withPermit(priority: InferencePriority, block: suspend () -> T): T
}

/**
 * FIFO within a priority, reader ahead of background. Implemented as an explicit waiter queue
 * rather than a semaphore because kotlinx's [kotlinx.coroutines.sync.Semaphore] has no priority
 * notion, and wrapping it cannot reorder waiters that are already parked inside it.
 */
class PriorityInferenceGate : InferenceGate {
    private val lock = Any()
    private val waiters = ArrayDeque<Waiter>()
    private var busy = false

    override suspend fun <T> withPermit(priority: InferencePriority, block: suspend () -> T): T {
        acquire(priority)
        try {
            return block()
        } finally {
            release()
        }
    }

    private suspend fun acquire(priority: InferencePriority) {
        val waiter = Waiter(priority)
        val acquiredNow = synchronized(lock) {
            // A free gate goes to a reader even when background waiters are queued: that is the
            // point of the priority. Background work waits while any reader is queued.
            if (!busy && (priority == InferencePriority.READER || waiters.none { it.priority == InferencePriority.READER })) {
                busy = true
                true
            } else {
                val firstBackground = waiters.indexOfFirst { it.priority == InferencePriority.BACKGROUND }
                if (priority == InferencePriority.READER && firstBackground >= 0) {
                    waiters.add(firstBackground, waiter)
                } else {
                    waiters.addLast(waiter)
                }
                false
            }
        }
        if (acquiredNow) return

        try {
            waiter.ready.await()
        } catch (error: CancellationException) {
            // The permit is handed over by completing `ready`, so a cancelled waiter must not
            // swallow it: either it was already handed over (give it back) or it is still queued
            // (leave the queue).
            var ownsPermit = false
            synchronized(lock) {
                if (waiter.ready.isCompleted) {
                    ownsPermit = true
                } else {
                    waiters.remove(waiter)
                }
            }
            if (ownsPermit) release()
            throw error
        }
    }

    private fun release() {
        // Completing inside the lock keeps hand-over atomic with a waiter's cancellation check.
        synchronized(lock) {
            val next = waiters.removeFirstOrNull()
            if (next == null) {
                busy = false
            } else {
                next.ready.complete(Unit)
            }
        }
    }

    private class Waiter(val priority: InferencePriority) {
        val ready = CompletableDeferred<Unit>()
    }
}
