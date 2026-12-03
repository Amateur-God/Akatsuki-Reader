// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.novel

import kotlin.math.roundToInt

/**
 * One-based screen-page progress inside the section on screen.
 *
 * A reflowable book has no stable page index: the total belongs to the document's current rendered
 * geometry, so this value is deliberately display-only and is never persisted as a reading position.
 */
data class NovelChapterPage(val current: Int, val total: Int) {
    init {
        require(total > 0) { "Page total must be positive" }
        require(current in 1..total) { "Current page must be within 1..total" }
    }

    override fun toString(): String = "$current/$total"

    companion object {
        /** Converts a fraction of the section's screen range to one-based page progress. */
        fun fromFraction(fraction: Float, total: Int): NovelChapterPage {
            val safeTotal = total.coerceAtLeast(1)
            val safeFraction = when {
                fraction.isNaN() || fraction == Float.NEGATIVE_INFINITY -> 0f
                fraction == Float.POSITIVE_INFINITY -> 1f
                else -> fraction.coerceIn(0f, 1f)
            }
            val current = if (safeTotal == 1) {
                1
            } else {
                (safeFraction * (safeTotal - 1)).roundToInt() + 1
            }
            return NovelChapterPage(current.coerceIn(1, safeTotal), safeTotal)
        }

        /**
         * Reads the continuous probe's display-only page fraction (`pf`) and screen total (`n`).
         * Missing or malformed geometry means the page field is unavailable, not a made-up `1/1`.
         */
        fun parseContinuous(raw: String?): NovelChapterPage? {
            if (raw.isNullOrBlank() || raw.trim() == "null") return null
            val total = PAGE_TOTAL.find(raw)?.groupValues?.get(1)?.toIntOrNull()
                ?.takeIf { it > 0 }
                ?: return null
            val fraction = PAGE_FRACTION.find(raw)?.groupValues?.get(1)?.toFloatOrNull()
                ?.takeIf { it.isFinite() }
                ?: return null
            return fromFraction(fraction, total)
        }

        private val PAGE_TOTAL = Regex(""""n":(\d+)""")
        private val PAGE_FRACTION = Regex(""""pf":([0-9.eE+-]+)""")
    }
}
// KMK <--
