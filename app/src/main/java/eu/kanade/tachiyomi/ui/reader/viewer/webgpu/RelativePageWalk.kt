// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import kotlin.math.abs

/**
 * Resolves pages relative to the viewer's current anchor, sharing navigation between requests.
 *
 * This is the navigation half of `WebGpuViewer.fetchPage`, kept Android-free so its work per
 * continuous render walk can be measured without a GPU. The renderer asks for indices 0..N in
 * several passes each frame. Resolving every index independently from the anchor makes that
 * O(N^2) linked-page steps before anything draws; retaining the sparse chain makes the first walk
 * O(N) and an unchanged later walk O(1) per lookup.
 *
 * Only non-null pages are cached: an adjacent chapter that has not loaded yet must remain
 * retryable. [isValid] is the production page-cache identity check, so an evicted/destroyed shell
 * is pruned and rebuilt rather than rendered. Validation covers the anchor, requested hit and
 * traversed pages, not every cached entry on every lookup. A different anchor starts a new chain,
 * and the bound prevents a large restore/jump from pinning a whole chapter outside the ordinary
 * page cache.
 */
internal class RelativePageWalk<P : Any>(
    private val cacheLock: Any? = null,
) {
    private var anchor: P? = null
    private val pages = mutableMapOf<Int, P>()
    private val lock: Any get() = cacheLock ?: this

    fun resolve(
        index: Int,
        anchor: P,
        step: (page: P, direction: Int) -> P?,
        isValid: (page: P) -> Boolean = { true },
    ): P? = synchronized(lock) {
        resolveInternal(index, anchor, step, isValid)
    }

    /** Resolve and compose under the same page-cache lock, so eviction cannot split validation/use. */
    fun <R> resolveAndUse(
        index: Int,
        anchor: P,
        step: (page: P, direction: Int) -> P?,
        isValid: (page: P) -> Boolean = { true },
        use: (page: P) -> R,
    ): R? = synchronized(lock) {
        val page = resolveInternal(index, anchor, step, isValid) ?: return@synchronized null
        use(page)
    }

    private fun resolveInternal(
        index: Int,
        anchor: P,
        step: (page: P, direction: Int) -> P?,
        isValid: (page: P) -> Boolean,
    ): P? {
        if (!isValid(anchor)) {
            if (this.anchor === anchor) {
                this.anchor = null
                pages.clear()
            }
            return null
        }
        if (this.anchor !== anchor) {
            this.anchor = anchor
            pages.clear()
            pages[0] = anchor
        }
        if (index == 0) return anchor
        pages[index]?.let { cached ->
            if (isValid(cached)) return cached
            pages.remove(index)
        }

        val direction = if (index > 0) 1 else -1
        var nearest = nearestCachedIndex(index, direction)
        while (nearest != null && !isValid(pages.getValue(nearest))) {
            pages.remove(nearest)
            nearest = nearestCachedIndex(index, direction)
        }
        val resolvedNearest = nearest ?: 0
        var page = pages.getValue(resolvedNearest)
        val offsets = if (direction > 0) resolvedNearest + 1..index else resolvedNearest - 1 downTo index
        for (offset in offsets) {
            page = step(page, direction) ?: return null
            if (!isValid(page)) return null
            pages[offset] = page
        }
        if (pages.size > MAX_CACHED_PAGES) {
            // Keep the new target: dropping it would make an unchanged large jump walk again.
            pages.clear()
            pages[0] = anchor
            pages[index] = page
        }
        return page
    }

    private fun nearestCachedIndex(index: Int, direction: Int): Int? = pages.keys
        .filter { cached ->
            if (direction > 0) cached in 0 until index else cached in (index + 1)..0
        }
        .minByOrNull { cached -> abs(index - cached) }

    private companion object {
        /** Covers both sides of the renderer's 24-page visible bound, with room for its tile margin. */
        const val MAX_CACHED_PAGES = 64
    }
}
// KMK <--
