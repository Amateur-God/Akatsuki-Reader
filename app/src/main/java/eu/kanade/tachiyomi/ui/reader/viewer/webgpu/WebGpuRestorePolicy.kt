// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

/** Select the fine-grained WebGPU anchor, falling back when a chapter's page list changed. */
internal fun restoreTargetIndex(requestedPage: Int, storedPage: Int?, pageCount: Int): Int {
    if (pageCount <= 0) return -1
    return storedPage?.takeIf { it in 0 until pageCount }
        ?: requestedPage.coerceIn(0, pageCount - 1)
}

/** Whether a fresh open must replace its shell before waiting for the fine-grained anchor. */
internal fun shouldMoveToRestoreTarget(
    currentChapterId: Long?,
    currentPageIndex: Int?,
    targetChapterId: Long,
    targetPageIndex: Int,
): Boolean = currentChapterId != targetChapterId || currentPageIndex != targetPageIndex

/** A continuous slot can restore once measured; paged zoom still needs decoded image bounds. */
internal fun restoreTargetReady(
    continuous: Boolean,
    decoded: Boolean,
    error: Boolean,
    pageWidth: Int,
    pageHeight: Int,
): Boolean = decoded || error || (continuous && pageWidth > 0 && pageHeight > 0)

/**
 * Whether a fresh open should restore the fine-grained anchor. A chapter already marked read
 * restarts at its first page, so its stored end-of-chapter anchor is not a resume point.
 */
internal fun shouldRestoreFeaturePosition(chapterRead: Boolean, hasStoredPosition: Boolean): Boolean =
    !chapterRead && hasStoredPosition
// KMK <--
