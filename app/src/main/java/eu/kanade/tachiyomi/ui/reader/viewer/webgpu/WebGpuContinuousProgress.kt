// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

/**
 * Chapter-aware page selection for the continuous reader's progress callback.
 *
 * The renderer's anchor changes when a page top is crossed, while read-through advances only when
 * a page bottom becomes visible. A chapter boundary must use the former immediately; ordinary page
 * progress deliberately keeps using the latter. Read-through from another chapter is stale by
 * definition and can never undo that boundary report.
 */
internal class WebGpuContinuousProgress<P : Any>(
    private val sameChapter: (first: P, second: P) -> Boolean,
) {
    private var activeChapterPage: P? = null
    private var lastReportedPage: P? = null

    @Synchronized
    fun update(
        currentPage: P?,
        readThroughPage: P?,
        readThroughChanged: Boolean,
        report: (P) -> Unit,
    ) {
        if (currentPage != null) {
            val active = activeChapterPage
            if (active == null || !sameChapter(active, currentPage)) {
                activeChapterPage = currentPage
                reportOnce(currentPage, report)
            }

            if (readThroughChanged && readThroughPage != null && sameChapter(readThroughPage, currentPage)) {
                reportOnce(readThroughPage, report)
            }
        } else if (readThroughChanged && readThroughPage != null) {
            activeChapterPage = readThroughPage
            reportOnce(readThroughPage, report)
        }
    }

    /** Records a target already reported by an explicit move so an older viewport cannot undo it. */
    @Synchronized
    fun reset(page: P?) {
        activeChapterPage = page
        lastReportedPage = page
    }

    private fun reportOnce(page: P, report: (P) -> Unit) {
        if (lastReportedPage === page) return
        lastReportedPage = page
        report(page)
    }
}
// KMK <--
