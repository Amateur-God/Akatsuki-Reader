// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import kotlin.math.min
import kotlin.math.roundToInt

internal const val LOADING_SPIN_PERIOD_MS = 1200
internal const val LOADING_ICON_RESOURCE_NAME = "ic_houri"

/** Splash-style cubic ease-in-out, one clockwise revolution per [LOADING_SPIN_PERIOD_MS]. */
internal fun loadingSpinEase(fraction: Float): Float {
    val t = fraction.coerceIn(0f, 1f)
    return if (t < 0.5f) {
        4f * t * t * t
    } else {
        1f - ((-2f * t + 2f).let { it * it * it } / 2f)
    }
}

/** The reading is visible even for an indeterminate/cached load, and never exceeds 100%. */
internal fun loadingProgressPercent(progress: Float): Int =
    (progress.coerceIn(0f, 1f) * 100).toInt()

internal data class LoadingPageFootprint(val width: Int, val height: Int)

/** First-viewport loading chrome geometry, in the Compose page's own units. */
internal data class ContinuousLoadingLayout(
    val firstViewportHeight: Float,
    val contentScale: Float,
)

/**
 * Aspect-preserving page dimensions for a continuous placeholder. The capture is capped, while
 * v60's width-fit slot math restores the true display height instead of reflowing on decode.
 */
internal fun predictedLoadingFootprint(
    imageWidth: Int,
    imageHeight: Int,
    maxCaptureSide: Int = 2048,
): LoadingPageFootprint? {
    if (imageWidth <= 0 || imageHeight <= 0 || maxCaptureSide <= 0) return null
    val scale = min(1f, maxCaptureSide.toFloat() / maxOf(imageWidth, imageHeight))
    return LoadingPageFootprint(
        (imageWidth * scale).roundToInt().coerceIn(1, maxCaptureSide),
        (imageHeight * scale).roundToInt().coerceIn(1, maxCaptureSide),
    )
}

/**
 * The loading chrome's frame height: the page's first viewport once it is measured, or the
 * viewport itself while the page is still unsized. A zero-height frame clipped the icon,
 * percentage and stage away exactly while a new page had nothing else on screen.
 */
internal fun loadingChromeHeight(layout: ContinuousLoadingLayout, viewportHeight: Float): Float {
    val known = layout.firstViewportHeight
    if (known.isFinite() && known > 0f) return known
    return viewportHeight.takeIf { it.isFinite() && it > 0f } ?: 0f
}

/** Resolve the viewport width that actually fits the continuous content column. */
internal fun continuousLoadingViewportWidth(
    screenWidth: Float,
    surfaceWidth: Int,
    columnWidth: Int,
): Float {
    if (!screenWidth.isFinite() || screenWidth <= 0f) return 0f
    if (surfaceWidth <= 0 || columnWidth <= 0) return screenWidth
    return screenWidth * columnWidth.coerceAtMost(surfaceWidth) / surfaceWidth
}

/** Resolve the loading chrome's footprint and its inverse of the renderer's width-fit scale. */
internal fun continuousLoadingLayout(
    pageWidth: Float,
    pageHeight: Float,
    viewportWidth: Float,
    viewportHeight: Float,
): ContinuousLoadingLayout {
    val safePageHeight = pageHeight.takeIf { it.isFinite() && it > 0f } ?: 0f
    if (
        !pageWidth.isFinite() || pageWidth <= 0f ||
        !viewportWidth.isFinite() || viewportWidth <= 0f ||
        !viewportHeight.isFinite() || viewportHeight <= 0f
    ) {
        return ContinuousLoadingLayout(safePageHeight, 1f)
    }

    val viewportInPageUnits = pageWidth.toDouble() * viewportHeight / viewportWidth
    val contentScale = (pageWidth.toDouble() / viewportWidth).toFloat()
    return ContinuousLoadingLayout(
        firstViewportHeight = min(safePageHeight.toDouble(), viewportInPageUnits).toFloat(),
        contentScale = contentScale.takeIf { it.isFinite() && it > 0f } ?: 1f,
    )
}
// KMK <--
