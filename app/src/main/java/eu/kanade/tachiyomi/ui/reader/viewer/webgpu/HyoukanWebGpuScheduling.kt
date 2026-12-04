// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import java.util.WeakHashMap

private val scrollDirections = WeakHashMap<WebGpuViewer, Int>()

internal fun WebGpuViewer.noteFeatureScrollDirection(delta: Int) {
    if (delta != 0) synchronized(scrollDirections) { scrollDirections[this] = if (delta > 0) 1 else -1 }
}

/** Signed distance in the current chapter; cross-chapter shells stay in the OTHER band. */
internal fun WebGpuViewer.featureDecodeDistance(page: ViewerReaderPage): Int? {
    val current = currentPage as? ViewerReaderPage ?: return null
    if (current.page.chapter.chapter.id != page.page.chapter.chapter.id) return null
    return page.page.index - current.page.index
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
