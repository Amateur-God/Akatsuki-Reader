// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

private class DecodeObservabilityState {
    val active = ConcurrentHashMap<String, DecodeTrace>()
    val activePages = ConcurrentHashMap<String, ViewerReaderPage>()
    val attempts = ConcurrentHashMap<String, Int>()
    val lastAttemptAt = ConcurrentHashMap<String, Long>()
    val lastDemandAt = ConcurrentHashMap<String, Long>()
    val loadingStarts = ConcurrentHashMap<String, Long>()
    val loadingPages = ConcurrentHashMap<String, ViewerReaderPage>()
    val outcomes = object : LinkedHashMap<String, String>(DECODE_OUTCOME_CAP, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > DECODE_OUTCOME_CAP
    }
}

private val decodeObservabilityStates = WeakHashMap<WebGpuViewer, DecodeObservabilityState>()

@Synchronized
private fun decodeObservabilityState(viewer: WebGpuViewer): DecodeObservabilityState =
    decodeObservabilityStates.getOrPut(viewer) { DecodeObservabilityState() }

private fun decodeKey(page: ViewerPage): String = when (page) {
    is ViewerReaderPage -> "${page.page.chapter.chapter.id}:${page.page.index}"
    else -> "transition:${page.prevChapter?.chapter?.id}:${page.nextChapter?.chapter?.id}"
}

internal fun WebGpuViewer.beginFeatureDecode(page: ViewerReaderPage): DecodeTrace {
    val trace = DecodeTrace(
        chapterId = page.page.chapter.chapter.id ?: -1L,
        pageIndex = page.page.index,
        startedAtMs = System.currentTimeMillis(),
    )
    val state = decodeObservabilityState(this)
    val key = decodeKey(page)
    // A second trace for the same page replaces the first one. The replaced trace is finished
    // rather than dropped: an active trace nobody owns any more is a trace the watchdog watches
    // forever, and a page it recovers is a page recovered for the wrong reason.
    val previous = state.active[key]
    if (previous != null && previous !== trace) {
        finishFeatureDecode(page, previous, "superseded")
    }
    state.active[key] = trace
    state.activePages[key] = page
    return trace
}

internal fun WebGpuViewer.finishFeatureDecode(
    page: ViewerReaderPage,
    trace: DecodeTrace,
    outcome: String,
    downsampled: Boolean = trace.downsampled,
) {
    if (trace.finished) return
    trace.complete(outcome)
    val state = decodeObservabilityState(this)
    val key = decodeKey(page)
    state.active.remove(key, trace)
    // The page mapping belongs to the trace that is active now: a trace that was handed over
    // finishes late, and must not unmap the trace that took the page from it.
    val active = state.active[key]
    if (active == null || active === trace) {
        state.activePages.remove(key, page)
    }
    resetFeatureStallAttemptsForCachedSuccess(page)
    recordFeatureDecodeOutcome(page, outcome)
    WebGpuDiagnostics.recordDecode(
        outcome,
        (System.currentTimeMillis() - trace.startedAtMs).coerceAtLeast(0L),
        key,
        downsampled,
    )
}

/** Fresh bytes reset the stuck ladder's cooldown, never its attempt count or requery budget. */
internal fun WebGpuViewer.noteFeatureSourceRequery(page: ViewerReaderPage) {
    decodeObservabilityState(this).lastAttemptAt[decodeKey(page)] = 0L
}

/** A real load/watch attempt; the token prevents an old finally from clearing its replacement. */
internal fun WebGpuViewer.noteFeaturePageLoadStarted(page: ViewerReaderPage): Long {
    val state = decodeObservabilityState(this)
    val key = decodeKey(page)
    val startedAt = System.currentTimeMillis().coerceAtLeast(1L)
    state.loadingStarts[key] = startedAt
    state.loadingPages[key] = page
    return startedAt
}

internal fun WebGpuViewer.noteFeaturePageLoadFinished(page: ViewerReaderPage, startedAt: Long) {
    val state = decodeObservabilityState(this)
    val key = decodeKey(page)
    if (state.loadingStarts.remove(key, startedAt)) {
        state.loadingPages.remove(key, page)
    }
}

/** Recovery cancels the watch; clear its old deadline before a replacement load registers. */
internal fun WebGpuViewer.clearFeaturePageLoad(page: ViewerReaderPage) {
    val state = decodeObservabilityState(this)
    val key = decodeKey(page)
    state.loadingStarts.remove(key)
    state.loadingPages.remove(key, page)
}

internal data class FeaturePageLoadSnapshot(
    val page: ViewerReaderPage,
    val startedAtMs: Long,
)

internal fun WebGpuViewer.snapshotFeaturePageLoads(): List<FeaturePageLoadSnapshot> =
    decodeObservabilityState(this).loadingPages.entries.mapNotNull { (key, page) ->
        decodeObservabilityState(this).loadingStarts[key]?.let { startedAt ->
            FeaturePageLoadSnapshot(page, startedAt)
        }
    }

/** Continuous render demand refreshes absence tracking; only a real absence re-arms GIVE_UP. */
internal fun WebGpuViewer.noteFeatureDemand(page: ViewerReaderPage) {
    val state = decodeObservabilityState(this)
    val key = decodeKey(page)
    synchronized(state) {
        val now = System.currentTimeMillis()
        val lastDemand = state.lastDemandAt.put(key, now) ?: 0L
        val lastAttempt = state.lastAttemptAt[key] ?: 0L
        if (stuckRetryDemandReset(now, lastDemand, lastAttempt)) {
            state.attempts.remove(key)
            state.lastAttemptAt.remove(key)
        }
    }
}

internal fun WebGpuViewer.featureDecodeRetryAllowed(page: ViewerReaderPage): Boolean =
    stuckRetryAllowed(decodeObservabilityState(this).attempts[decodeKey(page)] ?: 0)

/** A successful decode or explicit user retry starts a genuinely new ladder. */
internal fun WebGpuViewer.resetFeatureStallAttempts(page: ViewerReaderPage) {
    val state = decodeObservabilityState(this)
    val key = decodeKey(page)
    synchronized(state) {
        state.attempts.remove(key)
        state.lastAttemptAt.remove(key)
    }
}

/** Cache identity and the keyed reset are one atomic decision; an old shell cannot reset its twin. */
private fun WebGpuViewer.resetFeatureStallAttemptsForCachedSuccess(page: ViewerReaderPage) {
    synchronized(lock) {
        if (pageInCache(page) && page.isDecoded) resetFeatureStallAttempts(page)
    }
}

internal fun WebGpuViewer.recordFeatureEviction(page: ViewerPage) {
    WebGpuDiagnostics.recordEviction(decodeKey(page))
}

internal fun WebGpuViewer.recordFeatureDecodeOutcome(page: ViewerPage, outcome: String) {
    synchronized(decodeObservabilityState(this).outcomes) {
        decodeObservabilityState(this).outcomes[decodeKey(page)] = outcome
    }
}

internal fun WebGpuViewer.lastFeatureDecodeOutcome(page: ViewerPage): String? =
    synchronized(decodeObservabilityState(this).outcomes) {
        decodeObservabilityState(this).outcomes[decodeKey(page)]
    }

internal fun WebGpuViewer.snapshotActiveDecodes(): List<DecodeTrace> =
    decodeObservabilityState(this).active.values.toList()

internal fun WebGpuViewer.startFeatureDecodeWatchdog() {
    scope.launch {
        while (isActive) {
            try {
                val hasWork = snapshotActiveDecodes().isNotEmpty() || snapshotFeaturePageLoads().isNotEmpty()
                if (!hasWork) {
                    delay(10_000L)
                    continue
                }
                delay(DECODE_WATCHDOG_TICK_MS)
                snapshotActiveDecodes().forEach { trace ->
                    // Native inference cannot be cancelled: re-driving it discards the result
                    // while the worker stays blocked in the same call.
                    if (stuckStageIsUninterruptible(trace.stage)) return@forEach
                    if (trace.reportStallIfDue(System.currentTimeMillis(), { "depth=${featureDecodeQueueDepth()}" })) {
                        WebGpuDiagnostics.recordStall()
                        val viewer = this@startFeatureDecodeWatchdog
                        val page = decodeObservabilityState(viewer).activePages.entries.firstOrNull {
                            decodeObservabilityState(viewer).active[it.key] === trace
                        }?.value ?: return@forEach
                        recoverFeatureStall(page, trace)
                    }
                }
                snapshotFeaturePageLoads().forEach { load ->
                    if (!stuckLoadRecoveryDue(System.currentTimeMillis(), load.startedAtMs)) return@forEach
                    WebGpuDiagnostics.recordStall()
                    recoverFeatureStall(load.page, trace = null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A failed observation tick must not kill the watchdog.
            }
        }
    }
}

private const val DECODE_WATCHDOG_TICK_MS = 1_000L

private fun WebGpuViewer.recoverFeatureStall(page: ViewerReaderPage, trace: DecodeTrace?) = synchronized(lock) {
    if (!pageInCache(page)) return
    val state = decodeObservabilityState(this)
    val key = decodeKey(page)
    val attempt = synchronized(state) {
        val now = System.currentTimeMillis()
        val last = state.lastAttemptAt[key] ?: 0L
        if (!stuckRetryDue(now, last)) return
        ((state.attempts[key] ?: 0) + 1).also { next ->
            state.attempts[key] = next
            state.lastAttemptAt[key] = now
        }
    }
    val action = stuckLadderActionFor(attempt)
    WebGpuDiagnostics.recordLadder(action.name)
    when (action) {
        StuckLadderAction.REQUEUE -> recoverFeaturePage(page, rebuild = false, requeue = true)
        StuckLadderAction.REBUILD -> recoverFeaturePage(page, rebuild = true, requeue = true)
        StuckLadderAction.GIVE_UP -> {
            recoverFeaturePage(page, rebuild = true, requeue = false)
            if (trace != null) {
                finishFeatureDecode(page, trace, "stuck-give-up")
            } else {
                recordFeatureDecodeOutcome(page, "stuck-load-give-up")
            }
        }
    }
}

internal fun WebGpuViewer.destroyFeatureDecodeObservability() {
    synchronized(decodeObservabilityStates) { decodeObservabilityStates.remove(this) }
}
// KMK <--
