// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import android.os.SystemClock
import ca.mpreg.webgpuviewer.viewer.ImagePage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.util.WeakHashMap

private class HyoukanMemoryState(val budget: WebGpuMemoryBudget) {
    var active = true
    var pressureLast: MemoryPressure? = null
    var pressureSinceMs = 0L
    var lastShrinkAt = 0L

    /**
     * The pressure level the reader last *acted on* with a low-memory response.
     *
     * The response evicts the tile cache, which is what makes the page under the reader's fingers
     * blur and re-tile (issue #132). A device can sit at one pressure level for a whole session,
     * so the response has to be an edge - a new or worse signal - rather than a level that is
     * re-answered on every poll. Cleared on full recovery; low-RAM re-arm instead records ROOMY so
     * only a later squeeze acts again.
     */
    var actedAtPressure: MemoryPressure? = null
}

private val memoryStates = WeakHashMap<WebGpuViewer, HyoukanMemoryState>()

@Synchronized
private fun memoryState(viewer: WebGpuViewer): HyoukanMemoryState =
    memoryStates.getOrPut(viewer) { HyoukanMemoryState(WebGpuMemoryBudget(viewer.activity)) }

/** Shared accessor for the existing budget logging/diagnostics API. */
internal val WebGpuViewer.memoryBudget: WebGpuMemoryBudget
    get() = memoryState(this).budget

internal fun estimatedFeaturePageBytes(image: ImagePage): Long = when (image) {
    is ImagePage.ImageSpread ->
        (image.left?.let(::estimatedFeaturePageBytes) ?: 0L) +
            (image.right?.let(::estimatedFeaturePageBytes) ?: 0L)
    is ImagePage.ImageSingle -> estimatedResidentImageBytes(
        width = image.width,
        height = image.height,
        hasPixels = image !is ImagePage.Compose || image.currentImage != null,
    )
    else -> 0L
}

internal fun WebGpuViewer.startMemoryMonitor() {
    applyMemoryBudget("open")
    scope.launch {
        var criticalForMs = 0L
        try {
            while (isActive) {
                val pressure = memoryBudget.budget().pressure
                val idle = isReaderIdle()
                val waitMs = when {
                    idle -> IDLE_SAMPLE_INTERVAL_MS
                    pressure == MemoryPressure.CRITICAL -> criticalBackoffMs(criticalForMs)
                    else -> sampleIntervalMs(pressure)
                }
                delay(waitMs)
                if (!isActive) break
                applyMemoryBudget(if (idle) "poll-idle" else "poll")
                criticalForMs = if (pressure == MemoryPressure.CRITICAL) criticalForMs + waitMs else 0L
            }
        } catch (_: CancellationException) {
            // Normal teardown.
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Memory monitor stopped" }
        }
    }
}

internal fun WebGpuViewer.isReaderIdle(): Boolean {
    if (!scope.isActive || !memoryState(this).active) return true
    return runCatching { !getView().isAttachedToWindow }.getOrDefault(false)
}

private const val IDLE_SAMPLE_INTERVAL_MS = 10_000L

internal fun WebGpuViewer.applyMemoryBudget(reason: String) {
    if (!scope.isActive) return
    val state = memoryState(this)
    val budget = state.budget.sample()
    runCatching { viewerState.setCacheByteBudget(budget.tileCacheBytes) }
    WebGpuDiagnostics.recordBudget(budget.describe())

    val previous = state.pressureLast
    if (previous != budget.pressure) state.pressureSinceMs = SystemClock.elapsedRealtime()
    state.pressureLast = budget.pressure

    val action = memoryBudgetAction(
        actedAtPressure = state.actedAtPressure,
        current = budget.pressure,
        currentUnchangedForMs = SystemClock.elapsedRealtime() - state.pressureSinceMs,
        sinceShrinkMs = SystemClock.elapsedRealtime() - state.lastShrinkAt,
        shouldShrink = state.budget.shouldShrinkDecodedPages(),
        explicitTrim = reason == "trim",
    )
    when (action) {
        MemoryBudgetAction.SHED -> {
            state.actedAtPressure = budget.pressure
            state.lastShrinkAt = SystemClock.elapsedRealtime()
            shrinkDecodedPagesForMemory(budget.decodedPagesBytes)
            runCatching { viewerState.onLowMemory() }
        }
        MemoryBudgetAction.RECOVER -> runCatching { viewerState.restoreMemoryBudget() }
        MemoryBudgetAction.REARM -> Unit
        MemoryBudgetAction.NONE -> Unit
    }
    when (action) {
        MemoryBudgetAction.RECOVER -> state.actedAtPressure = null
        // A low-RAM REARM must stay quiet at ROOMY. Keeping ROOMY as the marker makes only a new
        // TIGHT/CRITICAL squeeze destructive; clearing it would shed again on the very next poll.
        MemoryBudgetAction.REARM -> state.actedAtPressure = budget.pressure
        else -> Unit
    }
    if (action != MemoryBudgetAction.NONE || state.budget.shouldShrinkDecodedPages()) {
        if (previous != budget.pressure) logMemoryBudget("$reason -> ${budget.describe()}")
    }
}

internal fun WebGpuViewer.setMemoryReaderActive(active: Boolean) {
    memoryState(this).active = active
    if (active) applyMemoryBudget("foreground")
}

internal fun WebGpuViewer.destroyHyoukanMemory() {
    synchronized(memoryStates) { memoryStates.remove(this) }
}
// KMK <--
