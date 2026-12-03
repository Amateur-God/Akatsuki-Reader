// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import ca.mpreg.webgpuviewer.renderer.GpuTrace
import ca.mpreg.webgpuviewer.renderer.WebGpuRenderer
import ca.mpreg.webgpuviewer.viewer.ImagePage
import ca.mpreg.webgpuviewer.viewer.RenderProbe
import exh.log.xLogE
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.util.WeakHashMap

private class HyoukanDiagnosticState {
    var presentedAtStart = 0L
    var parksAtStart = 0
    var sawDrawnPage = false
    var recoveryInFlight = false
    val lossListener = WebGpuRenderer.Companion.DeviceLostListener { reason, message ->
        WebGpuUploadPace.noteDeviceLoss(System.currentTimeMillis())
        WebGpuDiagnostics.recordDeviceLoss("reason=$reason message=${message.take(240)}")
    }
    val recoveredListener = WebGpuRenderer.Companion.DeviceRecoveredListener {
        WebGpuDiagnostics.recordRecovery(true)
    }
}

private val diagnosticStates = WeakHashMap<WebGpuViewer, HyoukanDiagnosticState>()

@Synchronized
private fun diagnosticState(viewer: WebGpuViewer): HyoukanDiagnosticState =
    diagnosticStates.getOrPut(viewer) { HyoukanDiagnosticState() }

internal fun WebGpuViewer.beginFeatureDiagnostics() {
    val state = diagnosticState(this)
    state.presentedAtStart = viewerState.renderer.presentedFrames
    state.parksAtStart = viewerState.renderer.surfaceParkCount
    RenderProbe.beginSession()
    WebGpuDiagnostics.beginSession(
        "tier=${memoryBudget.deviceTier} ${memoryBudget.budget().describe()} " +
            "surface=${viewerState.width}x${viewerState.height} gen=${WebGpuRenderer.deviceGeneration} " +
            "tileCache=${WebGpuRenderer.tileCacheUsable} mode=${if (isContinuous) "continuous" else "paged"}",
    )
    WebGpuHealth.markDegradedSessionInFlight(activity)
    WebGpuRenderer.addDeviceLostListener(state.lossListener)
    WebGpuRenderer.addDeviceRecoveredListener(state.recoveredListener)
    viewerState.onPageDrawn = { page ->
        WebGpuDiagnostics.recordPageDrawn()
        if (!state.sawDrawnPage) {
            state.sawDrawnPage = true
            WebGpuDiagnostics.recordDrawnPage(describeFeatureDrawnPage(page))
        }
    }
    viewerState.onRenderUnavailable = { reason ->
        if (!state.recoveryInFlight && scope.isActive) {
            state.recoveryInFlight = true
            scope.launch {
                val recovered = runCatching { viewerState.recoverFromDeviceLoss() }.getOrDefault(false)
                if (!recovered) WebGpuDiagnostics.recordRecovery(false)
                state.recoveryInFlight = false
                logcat(LogPriority.WARN) {
                    "WebGPU render unavailable (${reason ?: "unknown"}); recovery=$recovered"
                }
            }
        }
    }
}

private fun describeFeatureDrawnPage(page: ImagePage): String {
    val single = page as? ImagePage.ImageSingle
    return "${page.width}x${page.height} scale=${page.scale} x=${page.x} y=${page.y} " +
        "home=${page.homeScale} mips=${single?.image?.mipmaps?.size ?: 0} hq=${single?.highQuality == true}"
}

internal fun WebGpuViewer.closeFeatureDiagnostics() {
    val state = diagnosticState(this)
    viewerState.onPageDrawn = null
    viewerState.onRenderUnavailable = null
    WebGpuRenderer.removeDeviceLostListener(state.lossListener)
    WebGpuRenderer.removeDeviceRecoveredListener(state.recoveredListener)

    val presented = (viewerState.renderer.presentedFrames - state.presentedAtStart)
        .coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val parks = (viewerState.renderer.surfaceParkCount - state.parksAtStart).coerceAtLeast(0)
    WebGpuDiagnostics.recordPresentedFrames(presented)
    WebGpuDiagnostics.recordPark(parks)
    WebGpuDiagnostics.recordFinalGpu(
        "${viewerState.renderer.debugSummary} frames=$presented parks=$parks " +
            "${RenderProbe.summary()} ${GpuTrace.textureSummary()}",
    )
    val verdict = sessionVerdict(
        SessionFacts(
            deadAtExit = !WebGpuRenderer.isAvailable,
            surfaceParks = parks,
            decodedPages = WebGpuDiagnostics.decodedPages(),
            durationMs = WebGpuDiagnostics.sessionDurationMs(),
            anyPageDrawn = WebGpuDiagnostics.anyPageDrawn(),
            presentedFrames = presented,
            deviceLosses = WebGpuDiagnostics.deviceLossCount(),
        ),
    )
    if (verdict == SessionVerdict.HEALTHY) {
        WebGpuHealth.recordHealthySession(activity)
    } else {
        WebGpuHealth.recordStrike(activity)
    }
    WebGpuHealth.clearDegradedSessionInFlight(activity)
    logcat(LogPriority.INFO) { "WebGPU session verdict=$verdict ${WebGpuDiagnostics.summary()}" }
    if (WebGpuDiagnostics.isNotable()) {
        xLogE("WebGPU reader session $verdict\n${WebGpuDiagnostics.render()}")
    }
    synchronized(diagnosticStates) { diagnosticStates.remove(this) }
}
// KMK <--
