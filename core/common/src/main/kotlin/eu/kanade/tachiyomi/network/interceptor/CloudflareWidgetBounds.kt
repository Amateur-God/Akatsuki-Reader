package eu.kanade.tachiyomi.network.interceptor

// KMK -->
/**
 * Bounding box of a verification widget in CSS pixels.
 *
 * Ported from xkana-shii/komikku `ChallengeAttempt.WidgetBounds`, original author kana-shii
 * (deiimos.mars@gmail.com), Apache-2.0. Future commit trailer:
 * `Co-authored-by: kana-shii <deiimos.mars@gmail.com>`.
 */
data class CloudflareWidgetBounds(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    companion object {
        const val EVENT_PREFIX = "widget:"
        private const val MIN_SIZE = 20f
        private const val MAX_SIZE = 4000f

        /** Parses `widget:left,top,width,height`; null for malformed or implausible bounds. */
        fun parse(event: String): CloudflareWidgetBounds? {
            if (!event.startsWith(EVENT_PREFIX)) return null
            val parts = event
                .removePrefix(EVENT_PREFIX)
                .split(',')
                .map { it.trim().toFloatOrNull() ?: return null }
            if (parts.size != 4 || parts.any { it.isNaN() || it.isInfinite() }) return null

            val (left, top, width, height) = parts
            if (width < MIN_SIZE || height < MIN_SIZE || width > MAX_SIZE || height > MAX_SIZE) return null
            return CloudflareWidgetBounds(left = left, top = top, width = width, height = height)
        }
    }
}
// KMK <--
