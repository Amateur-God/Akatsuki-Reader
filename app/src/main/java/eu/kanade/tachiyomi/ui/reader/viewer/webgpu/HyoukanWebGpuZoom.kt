// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import ca.mpreg.webgpuviewer.viewer.ImagePage
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView.ZoomStartPosition

internal fun resolveZoomStartPosition(prefValue: Int, isReversed: Boolean): ZoomStartPosition = when (prefValue) {
    1 -> if (isReversed) ZoomStartPosition.RIGHT else ZoomStartPosition.LEFT
    2 -> ZoomStartPosition.LEFT
    3 -> ZoomStartPosition.RIGHT
    else -> ZoomStartPosition.CENTER
}

internal const val FIT_SCALE_WIDTH = 3
internal const val FIT_SCALE_HEIGHT = 4
internal const val FIT_SCALE_ORIGINAL = 5
internal const val MIN_HOME_SCALE = 0.01f
internal const val WIDE_PAGE_MIN_ASPECT = 1.1f
internal const val MIN_PAGE_WIDTH = 8

internal fun resolveFitModeScale(
    scaleType: Int,
    contentWidth: Float,
    contentHeight: Float,
    trimWidth: Float,
    trimHeight: Float,
): Float? {
    if (scaleType != FIT_SCALE_WIDTH && scaleType != FIT_SCALE_HEIGHT && scaleType != FIT_SCALE_ORIGINAL) return null
    if (trimWidth <= 0f || trimHeight <= 0f) return null
    return when (scaleType) {
        FIT_SCALE_WIDTH -> contentWidth / trimWidth
        FIT_SCALE_HEIGHT -> contentHeight / trimHeight
        else -> 1f
    }.coerceAtLeast(MIN_HOME_SCALE)
}

internal fun resolveOriginalSizeMinScale(
    contentWidth: Float,
    contentHeight: Float,
    pageWidth: Int,
    pageHeight: Int,
): Float = minOf(contentWidth / pageWidth, contentHeight / pageHeight).coerceAtLeast(MIN_HOME_SCALE)

internal fun resolveWideZoomScale(
    trimWidth: Int,
    trimHeight: Int,
    imageWidth: Int,
    imageHeight: Int,
    screenWidth: Int,
    screenHeight: Int,
): Float? {
    if (screenWidth <= 0 || screenHeight <= 0) return null
    if (trimWidth <= 0 || trimHeight <= 0 || imageWidth <= 0 || imageHeight <= 0) return null
    if (trimWidth <= screenWidth) return null
    val aspectRatio = minOf(
        trimWidth.toFloat() / trimHeight,
        imageWidth.toFloat() / imageHeight,
    )
    if (aspectRatio < WIDE_PAGE_MIN_ASPECT) return null
    if (aspectRatio <= 2f * screenWidth.toFloat() / screenHeight) return null
    return (screenWidth.toFloat() / (trimWidth / 2f)).takeIf { it.isFinite() && it > 0f }
}

internal fun resolveCutoutHomeY(
    cutoutPx: Float,
    trimTopY: Float,
    homeScale: Float,
    screenHeight: Float,
): Float {
    if (homeScale <= 0f || screenHeight <= 0f) return 0f
    return maxOf(0f, (cutoutPx - trimTopY) / (homeScale * screenHeight))
}

internal fun resolveViewportPageWidth(viewportWidth: Int, half: Boolean): Int {
    if (viewportWidth < MIN_PAGE_WIDTH) return MIN_PAGE_WIDTH
    return if (half) (viewportWidth / 2).coerceAtLeast(MIN_PAGE_WIDTH) else viewportWidth
}

internal fun WebGpuViewer.applyZoomPolicy(page: ImagePage.ImageSingle) {
    if (isContinuous) return
    if (!isDualPageMode()) {
        if (!applyWideZoomIfNeeded(page)) applyFitModeAnchor(page)
    }
    applyDoubleTapZoomPolicy(page)
}

/** The disable-zoom-in preference caps the page at its computed home, not its parentless sentinel. */
internal fun WebGpuViewer.applyDoubleTapZoomPolicy(page: ImagePage.ImageSingle) {
    if (isContinuous) return
    if (!readerPreferences.pagedDisableZoomIn().get()) {
        page.maxScaleAtHome = false
        page.maxScale = -1f
        return
    }
    page.maxScaleAtHome = true
    if (page.parent != null && page.scale > page.homeScale) page.home()
}
// KMK <--
