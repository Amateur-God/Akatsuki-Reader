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
// KMK <--
