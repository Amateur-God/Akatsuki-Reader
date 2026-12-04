// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

/** Whether a cached page may be selected for residency or memory-budget eviction. */
internal fun canEvictViewerPage(
    isReference: Boolean,
    isKeep: Boolean,
    isCurrent: Boolean,
    isPinned: Boolean,
    isOnScreen: Boolean,
    isInFlight: Boolean,
): Boolean {
    return !isReference && !isKeep && !isCurrent && !isPinned && !isOnScreen && !isInFlight
}

/** RGBA pixels plus a full mip chain, for content that actually owns a GPU image. */
internal fun estimatedResidentImageBytes(width: Int, height: Int, hasPixels: Boolean): Long {
    if (!hasPixels) return 0L
    val pixels = width.toLong() * height.toLong()
    return if (pixels <= 0L) 0L else pixels * 4L * 4L / 3L
}
// KMK <--
