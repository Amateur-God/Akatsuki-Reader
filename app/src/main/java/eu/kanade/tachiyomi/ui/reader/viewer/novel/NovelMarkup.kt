// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.novel

import mihon.core.archive.stripImages

/** Render-time markup transforms and the matching inline-cache identity. Android-free by design. */
object NovelMarkup {

    /** One consistent settings snapshot for both a build and the cache key it is stored under. */
    data class Settings(
        val showImages: Boolean,
        val plainCleanup: NovelPlainText.Cleanup,
    )

    /** Converts plain text when needed, then strips images before the inliner can fetch them. */
    fun of(source: String, plainText: Boolean, settings: Settings): String {
        val converted = if (plainText) NovelPlainText.toHtml(source, settings.plainCleanup) else source
        return if (settings.showImages) converted else stripImages(converted)
    }

    /** Every input that can change [of]'s answer for a document. */
    fun cacheSuffix(plainText: Boolean, settings: Settings): String = buildString {
        append("-images-")
        append(if (settings.showImages) '1' else '0')
        if (plainText) {
            append('-')
            append(settings.plainCleanup.cacheToken)
        }
    }
}
// KMK <--
