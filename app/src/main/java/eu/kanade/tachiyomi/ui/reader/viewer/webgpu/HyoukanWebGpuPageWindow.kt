// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters

private const val UNSEEN_VERSION = -1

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

// KMK <--
