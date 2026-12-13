// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import ca.mpreg.webgpuviewer.viewer.PageEntryAnimation

/**
 * Maps the stored setting to the renderer's entry style. Unknown or legacy values keep the
 * default, so a hand-edited or downgraded preference never breaks the reader.
 */
internal fun pageEntryAnimationOf(stored: String?): PageEntryAnimation = when (stored) {
    "NONE" -> PageEntryAnimation.NONE
    "FADE_IN" -> PageEntryAnimation.FADE_IN
    "GROW_IN" -> PageEntryAnimation.GROW_IN
    "SLIDE_SIDE" -> PageEntryAnimation.SLIDE_SIDE
    "TILES" -> PageEntryAnimation.TILES
    "JIGSAW" -> PageEntryAnimation.JIGSAW
    "ASSEMBLER" -> PageEntryAnimation.ASSEMBLER
    "MASONRY" -> PageEntryAnimation.MASONRY
    else -> PageEntryAnimation.CONNECTED_TILE
}

/**
 * The entry-duration slider's bounds, in percent of each style's own timing. The span is wide
 * on purpose: the entry motion is front-loaded, so a narrow range around 100 barely changed
 * what the eye sees.
 */
internal const val PAGE_ENTRY_DURATION_MIN = 25
internal const val PAGE_ENTRY_DURATION_MAX = 400

/**
 * The stored percentage as a duration multiplier. A missing, out-of-range or legacy value is
 * clamped, so 1x remains today's timing and a restored preference can never stall the reader.
 */
internal fun pageEntryDurationScaleOf(percent: Int?): Float =
    ((percent ?: 100).coerceIn(PAGE_ENTRY_DURATION_MIN, PAGE_ENTRY_DURATION_MAX) / 100f)
// KMK <--
