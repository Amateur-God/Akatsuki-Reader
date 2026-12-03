// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters

internal const val CONTINUOUS_PAGE_CACHE_RADIUS = 64
private const val UNSEEN_VERSION = -1

/** Compatibility window for split reconciliation tests; v60 resolves live page links instead. */
internal class ContinuousPageWindow(val radius: Int) {
    private val slots = arrayOfNulls<ViewerPage>(2 * radius + 1)
    private val known = BooleanArray(2 * radius + 1)

    @Volatile
    var anchor: ViewerPage? = null

    fun isKnown(index: Int): Boolean = known[index + radius]
    fun get(index: Int): ViewerPage? = slots[index + radius]

    fun put(index: Int, page: ViewerPage?) {
        slots[index + radius] = page
        known[index + radius] = true
    }

    fun invalidate(index: Int) {
        known[index + radius] = false
    }

    fun reset(anchor: ViewerPage?) {
        this.anchor = anchor
        known.fill(false)
    }
}

internal class PageListWatch {
    private var seen = intArrayOf(UNSEEN_VERSION, UNSEEN_VERSION, UNSEEN_VERSION)

    fun isUnchanged(versions: IntArray): Boolean = versions.contentEquals(seen)
    fun current(): List<Int> = seen.toList()
    fun reset(versions: IntArray) {
        seen = versions.copyOf()
    }
}

internal fun ViewerChapters.pageListVersions(): IntArray = intArrayOf(
    currChapter.pageListVersion,
    prevChapter?.pageListVersion ?: UNSEEN_VERSION,
    nextChapter?.pageListVersion ?: UNSEEN_VERSION,
)

internal fun isInsidePreloadWindow(distance: Int?, ahead: Int, behind: Int): Boolean =
    distance != null &&
        (distance == 0 || distance in 1..ahead + 1 || distance in -(behind + 1)..-1)
// KMK <--
