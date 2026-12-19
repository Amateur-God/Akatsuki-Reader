// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import java.util.WeakHashMap

private val scrollDirections = WeakHashMap<WebGpuViewer, Int>()

internal fun WebGpuViewer.noteFeatureScrollDirection(delta: Int) {
    if (delta != 0) synchronized(scrollDirections) { scrollDirections[this] = if (delta > 0) 1 else -1 }
}

/**
 * Signed distance to [page], measured across the seam into the adjacent chapter.
 *
 * A page in the chapter the reader is scrolling into is the nearest content ahead, not an
 * unrelated shell: measuring only inside the current chapter put a new chapter's whole preload
 * window below pages far behind in the one already read, which is the boundary where the
 * workers should be filling ahead. See [crossChapterDecodeDistance].
 */
internal fun WebGpuViewer.featureDecodeDistance(page: ViewerReaderPage): Int? {
    val current = currentPage as? ViewerReaderPage ?: return null
    return crossChapterDecodeDistance(
        currentChapterId = current.page.chapter.chapter.id,
        currentIndex = current.page.index,
        currentChapterSize = current.page.chapter.pages?.size,
        pageChapterId = page.page.chapter.chapter.id,
        pageIndex = page.page.index,
        nextChapterId = current.nextChapter?.chapter?.id,
        prevChapterId = current.prevChapter?.chapter?.id,
        prevChapterSize = current.prevChapter?.pages?.size,
    )
}

internal fun WebGpuViewer.decodePriorityOf(page: ViewerReaderPage, rendererDemanded: Boolean): Int {
    val direction = synchronized(scrollDirections) { scrollDirections[this] ?: 1 }
    return decodePriorityFor(
        isCurrent = currentPage === page,
        isOnScreen = page.imagePage.isOnScreen,
        rendererDemanded = rendererDemanded,
        distance = featureDecodeDistance(page),
        scrollDirection = direction,
    )
}

internal fun WebGpuViewer.destroyFeatureScheduling() {
    synchronized(scrollDirections) { scrollDirections.remove(this) }
}
// KMK <--
