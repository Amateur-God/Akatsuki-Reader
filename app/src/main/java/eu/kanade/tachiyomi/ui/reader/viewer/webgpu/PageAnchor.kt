// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

/** App-owned persisted position model; the renderer no longer supplies a parallel anchor API. */
data class PageAnchor(
    val pageIndex: Int = 0,
    val documentY: Float = 0f,
    val offsetX: Float = 0f,
    val scale: Float = 1f,
    val fraction: Float = 0f,
) {
    companion object {
        const val MAX_PAGE_INDEX: Int = 1_000_000
    }
}
// KMK <--
