// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.novel

/**
 * How a paged document's page turn is animated — Moon+ Reader's flip list, reduced to the effects a
 * snapshot overlay can render honestly. Kept Android-free so preference and settings-flow checks can
 * link the real setting without pulling in the overlay.
 */
enum class PageTurnAnimation {
    /** No overlay: the turn is the bridge's instant scroll, exactly as before. */
    NONE,

    /** The old page slides off the edge the reader is heading for. */
    SLIDE_HORIZONTAL,

    /** The old page slides off the top (or bottom, going back). */
    SLIDE_VERTICAL,

    /** The old page dissolves into the new one. */
    FADE,

    /** The old page swings over on its spine — the simplified member of Moon+'s curl family. */
    CURL,
    ;

    val isNone: Boolean get() = this == NONE

    companion object {
        /** The animation a stored ordinal names; out-of-range values (old build, hand edit) read as none. */
        fun fromPreference(value: Int): PageTurnAnimation = entries.getOrElse(value) { NONE }
    }
}
// KMK <--
