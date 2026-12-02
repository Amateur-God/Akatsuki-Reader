// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.novel

/**
 * Access-order LRU for finished inline documents.
 *
 * The caller serializes access, because document builds must stay outside the cache's lock. This
 * class owns the retention arithmetic so it can be exercised without a WebView.
 */
internal class NovelInlineCache<K>(
    private val maxEntries: Int,
    private val maxChars: Long,
) {
    private val values = LinkedHashMap<K, String>(maxEntries, 0.75f, true)

    var retainedChars: Long = 0L
        private set

    val size: Int get() = values.size

    init {
        require(maxEntries > 0)
        require(maxChars >= 0L)
    }

    operator fun get(key: K): String? = values[key]

    operator fun set(key: K, value: String) {
        // Refusing an oversized build must not evict the useful neighbours already resident.
        if (value.length > maxChars) {
            values.remove(key)?.let { previous -> retainedChars -= previous.length }
            return
        }
        values.put(key, value)?.let { previous -> retainedChars -= previous.length }
        retainedChars += value.length
        trimToBudget()
    }

    fun clear() {
        values.clear()
        retainedChars = 0L
    }

    private fun trimToBudget() {
        while (values.size > maxEntries || retainedChars > maxChars) {
            val eldest = values.entries.iterator()
            if (!eldest.hasNext()) break
            retainedChars -= eldest.next().value.length
            eldest.remove()
        }
    }

    companion object {
        private const val MIN_CACHE_CHARS = 8L * 1024 * 1024
        private const val MAX_CACHE_CHARS = 32L * 1024 * 1024
        private const val HEAP_DIVISOR = 16L

        /**
         * Sizes retained markup from the actual Java heap rather than from the device's RAM.
         * Counting chars is deliberately conservative: a UTF-16-backed string costs twice its
         * length, so the nominal sixteenth of the heap can occupy at most an eighth of it.
         */
        internal fun maxCharsForHeap(heapBytes: Long): Long =
            (heapBytes.coerceAtLeast(0L) / HEAP_DIVISOR).coerceIn(MIN_CACHE_CHARS, MAX_CACHE_CHARS)
    }
}
// KMK <--
