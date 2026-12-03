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
    decodeObservabilityState(this).active[decodeKey(page)] = trace
    decodeObservabilityState(this).activePages[decodeKey(page)] = page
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
    decodeObservabilityState(this).active.remove(decodeKey(page), trace)
    decodeObservabilityState(this).activePages.remove(decodeKey(page), page)
    recordFeatureDecodeOutcome(page, outcome)
    WebGpuDiagnostics.recordDecode(
        outcome,
        (System.currentTimeMillis() - trace.startedAtMs).coerceAtLeast(0L),
        decodeKey(page),
        downsampled,
    )
}

/** Fresh bytes reset the stuck ladder's cooldown, never its attempt count or requery budget. */
internal fun WebGpuViewer.noteFeatureSourceRequery(page: ViewerReaderPage) {
    decodeObservabilityState(this).lastAttemptAt[decodeKey(page)] = 0L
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
                if (snapshotActiveDecodes().isEmpty()) {
                    delay(10_000L)
                    continue
                }
                delay(DECODE_WATCHDOG_TICK_MS)
                snapshotActiveDecodes().forEach { trace ->
                    if (trace.reportStallIfDue(System.currentTimeMillis(), { "depth=${featureDecodeQueueDepth()}" })) {
                        WebGpuDiagnostics.recordStall()
                        val viewer = this@startFeatureDecodeWatchdog
                        val page = decodeObservabilityState(viewer).activePages.entries.firstOrNull {
                            decodeObservabilityState(viewer).active[it.key] === trace
                        }?.value ?: return@forEach
                        recoverFeatureStall(page, trace)
                    }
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

private fun WebGpuViewer.recoverFeatureStall(page: ViewerReaderPage, trace: DecodeTrace) {
    val state = decodeObservabilityState(this)
    val key = decodeKey(page)
    val now = System.currentTimeMillis()
    val last = state.lastAttemptAt[key] ?: 0L
    if (!stuckRetryDue(now, last)) return
    val attempt = (state.attempts[key] ?: 0) + 1
    state.attempts[key] = attempt
    state.lastAttemptAt[key] = now
    val action = stuckLadderActionFor(attempt)
    WebGpuDiagnostics.recordLadder(action.name)
    when (action) {
        StuckLadderAction.REQUEUE -> recoverFeaturePage(page, rebuild = false, requeue = true)
        StuckLadderAction.REBUILD -> recoverFeaturePage(page, rebuild = true, requeue = true)
        StuckLadderAction.GIVE_UP -> {
            recoverFeaturePage(page, rebuild = true, requeue = false)
            finishFeatureDecode(page, trace, "stuck-give-up")
        }
    }
}

internal fun WebGpuViewer.logFeatureQueueDepth(reason: String) {
    val active = snapshotActiveDecodes().joinToString(",") {
        "ch=${it.chapterId}/i=${it.pageIndex}@${it.stage}"
    }.ifEmpty { "idle" }
    logcat(LogPriority.DEBUG) { "DecodeQueue $reason depth=${featureDecodeQueueDepth()} active=$active" }
}

internal fun WebGpuViewer.destroyFeatureDecodeObservability() {
    synchronized(decodeObservabilityStates) { decodeObservabilityStates.remove(this) }
}
// KMK <--
