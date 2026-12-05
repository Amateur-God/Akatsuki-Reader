// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import kotlin.math.max

/** Applies Hyoukan's webtoon controls without changing Mihon's continuous state machine. */
internal fun WebGpuViewer.applyContinuousFeatureSettings() {
    val host = this as? WebGpuViewerContinuous ?: return
    val state = viewerState as ImageViewerContinuousState
    val screenWidth = state.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
    state.forceColumnWidth = resolveColumnWidth(
        screenWidth,
        readerPreferences.webtoonSidePadding().get(),
    )
    state.pageGap = if (host.useGap) webgpuLongStrip.page.continuousGap / 100f else 0f
    state.homeScale = webgpuLongStrip.page.continuousMinWidth / 100f
    val lockToStrip = resolveContinuousZoomLock(longStrip.zoomOutDisabled)
    state.minScale = if (lockToStrip) 0f else 0.1f
    if (lockToStrip && state.scale < state.homeScale) state.scale = state.homeScale
}

internal fun WebGpuViewer.continuousPreloadAhead(): Int =
    max(readerPreferences.webgpuPreloadAhead().get(), (viewerState as? ImageViewerContinuousState)?.pagesBelow ?: 0)

internal fun WebGpuViewer.continuousPreloadBehind(): Int =
    max(readerPreferences.webgpuPreloadBehind().get(), (viewerState as? ImageViewerContinuousState)?.pagesAbove ?: 0)
// KMK <--
