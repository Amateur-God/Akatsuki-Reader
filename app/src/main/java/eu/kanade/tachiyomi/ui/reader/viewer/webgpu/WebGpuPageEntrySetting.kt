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
// KMK <--
