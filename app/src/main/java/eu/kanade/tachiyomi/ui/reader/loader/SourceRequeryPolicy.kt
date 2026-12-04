// KMK -->
package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.tachiyomi.data.cache.CHAPTER_CACHE_SEGMENT_KEY_SUFFIX

/** The source image and any legacy split key that addressed it, without duplicates. */
internal fun sourceRequeryCacheKeys(imageUrl: String?): List<String> {
    if (imageUrl.isNullOrEmpty()) return emptyList()
    val parent = imageUrl.substringBefore(CHAPTER_CACHE_SEGMENT_KEY_SUFFIX)
    return if (parent == imageUrl) listOf(imageUrl) else listOf(imageUrl, parent)
}

/**
 * Stable, per-page permission to ask a source for fresh bytes. The viewer owns one instance for its
 * whole lifetime, so replacing a page shell cannot reset the bound and turn retry into a request loop.
 */
internal class SourceRequeryAttempts {
    private val attempts = mutableMapOf<String, Int>()

    @Synchronized
    fun claim(key: String): Int? {
        val attempt = (attempts[key] ?: 0) + 1
        if (attempt > MAX_SOURCE_REQUERIES) return null
        attempts[key] = attempt
        return attempt
    }

    /** A loader that refused the request did not spend its one source requery. */
    @Synchronized
    fun unclaim(key: String) {
        val attempt = attempts[key] ?: return
        if (attempt <= 1) attempts.remove(key) else attempts[key] = attempt - 1
    }
}

internal const val MAX_SOURCE_REQUERIES = 1
// KMK <--
