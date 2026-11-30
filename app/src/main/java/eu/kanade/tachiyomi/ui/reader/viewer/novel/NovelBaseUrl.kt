// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.novel

import java.net.URI

/** Resolves the web-document half of [eu.kanade.tachiyomi.source.text.TextPage.baseHref]. */
object NovelBaseUrl {

    /**
     * An absolute HTTP(S) base, or null when the page has no usable web base.
     *
     * EPUB paths stay out: their source's `TextBaseUrlSource` maps them into the reserved archive
     * origin before this fallback is consulted. Webnovels and novel plugins need no such interface —
     * the API already carries their absolute chapter URL in `baseHref`.
     */
    fun webOrNull(baseHref: String?): String? {
        val candidate = baseHref?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val uri = try {
            URI(candidate)
        } catch (_: Exception) {
            return null
        }
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank()) return null
        return uri.toString()
    }
}
// KMK <--
