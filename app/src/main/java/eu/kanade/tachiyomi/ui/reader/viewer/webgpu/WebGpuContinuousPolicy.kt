// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import kotlin.math.min

/**
 * Whether the continuous strip is locked to the width it is fitted at.
 *
 * "Disable zoom out" means what it means in the legacy webtoon reader: the strip cannot be pulled
 * out past its fitted width, and a pinch out springs back to it. With the setting off the strip
 * may be pulled out to [CONTINUOUS_ZOOM_OUT_FLOOR] and stay there.
 *
 * The setting used to be read the other way round, which is what issue #139 reported: with the
 * setting on, the gesture floor was dropped to [CONTINUOUS_ZOOM_OUT_FLOOR], so zooming out still
 * worked and the strip stayed where the gesture left it.
 */
internal fun resolveContinuousZoomLock(zoomOutDisabled: Boolean): Boolean = zoomOutDisabled

/**
 * The scale a continuous gesture may settle at.
 *
 * 0 means the strip's own fitted width, which the renderer resolves from its live home scale - so
 * the floor follows the width the reader is set to rather than a number baked in here. A non-zero
 * floor lets the strip be pulled out past it, but never past the width it is fitted at.
 */
internal fun resolveContinuousMinScale(zoomOutDisabled: Boolean, homeScale: Float): Float =
    if (resolveContinuousZoomLock(zoomOutDisabled)) 0f else min(CONTINUOUS_ZOOM_OUT_FLOOR, homeScale)

/**
 * The scale the strip rests at.
 *
 * A locked strip that sits below the width it is fitted at - the setting was just turned on, or
 * the width the reader is set to changed - is pulled back to that width rather than left smaller
 * than the reader asked for.
 */
internal fun resolveContinuousRestingScale(zoomOutDisabled: Boolean, homeScale: Float, scale: Float): Float =
    if (resolveContinuousZoomLock(zoomOutDisabled) && scale < homeScale) homeScale else scale

/** How far out the strip may be pulled when zoom out is allowed, as a fraction of the viewport. */
internal const val CONTINUOUS_ZOOM_OUT_FLOOR = 0.1f
// KMK <--
