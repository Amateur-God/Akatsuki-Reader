// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState.ContinuousPosition
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.shouldPersistReadingPosition
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.WeakHashMap
import kotlin.math.abs

private const val RESTORE_POLL_LIMIT = 100

private class HyoukanRestoreState(val store: WebGpuReadingPositionStore) {
    var generation = 0
    var pendingChapterId: Long? = null
}

private val restoreStates = WeakHashMap<WebGpuViewer, HyoukanRestoreState>()

@Synchronized
private fun restoreState(viewer: WebGpuViewer): HyoukanRestoreState =
    restoreStates.getOrPut(viewer) { HyoukanRestoreState(WebGpuReadingPositionStore(viewer.activity)) }

/** Arms only a fresh chapter opening; a re-set caused by a settings change keeps the live position. */
internal fun WebGpuViewer.onFeatureChaptersSet(chapters: ViewerChapters, freshOpen: Boolean) {
    val state = restoreState(this)
    state.generation++
    state.pendingChapterId = null
    if (!freshOpen) return
    val chapter = chapters.currChapter.chapter
    val chapterId = chapter.id ?: return
    val pages = chapters.currChapter.pages ?: return
    val stored = state.store.load(chapterId)
    if (!shouldRestoreFeaturePosition(chapterRead = chapter.read, hasStoredPosition = stored != null)) {
        // A completed chapter restarts at its first page; drop the stale end anchor so a later
        // partial read starts from what it actually saved.
        if (chapter.read) state.store.clear(chapterId)
        return
    }
    val position = stored ?: return
    val targetIndex = restoreTargetIndex(
        requestedPage = chapters.currChapter.requestedPage,
        storedPage = position.pageIndex,
        pageCount = pages.size,
    )
    val target = pages.getOrNull(targetIndex) ?: return
    val current = (currentPage as? ViewerReaderPage)?.page
    if (
        shouldMoveToRestoreTarget(
            currentChapterId = current?.chapter?.chapter?.id,
            currentPageIndex = current?.index,
            targetChapterId = chapterId,
            targetPageIndex = target.index,
        )
    ) {
        // The fine-grained anchor selects the shell as well as the scroll offset. Otherwise the
        // readiness wait would expect a page the fresh open never navigated to.
        moveToPage(target)
    }
    state.pendingChapterId = chapterId
    if (isContinuous) {
        restoreContinuousAfterDecode(chapterId, target.index, position)
    } else {
        restorePagedZoomAfterDecode(
            chapterId,
            target.index,
            needed = position.zoom != 1f || position.offsetX != 0f,
            stored = position,
        )
    }
}

internal fun WebGpuViewer.restoreContinuousAfterDecode(
    chapterId: Long,
    targetIndex: Int,
    stored: WebGpuReadingPositionStore.PositionData,
) {
    val continuous = viewerState as? ImageViewerContinuousState ?: run {
        restoreState(this).pendingChapterId = null
        return
    }
    val restore = restoreState(this)
    val generationAtArm = restore.generation
    val anchorPage = currentPage
    val startDocY = runCatching { continuous.documentY }.getOrDefault(0f)
    scope.launch {
        try {
            if (!awaitFeatureRestoreTarget(chapterId, targetIndex, anchorPage)) return@launch
            if (restore.generation != generationAtArm) return@launch
            val nowDocY = runCatching { continuous.documentY }.getOrDefault(startDocY)
            if (!nowDocY.isFinite() || !startDocY.isFinite() || abs(nowDocY - startDocY) > 2f) return@launch
            continuous.restorePosition(
                ContinuousPosition(
                    documentY = stored.documentY,
                    scale = stored.zoom,
                    offsetX = stored.offsetX,
                    pageIndexHint = 0,
                    fractionWithinPage = stored.fraction,
                ),
            )
            continuous.invalidate()
        } finally {
            if (restore.pendingChapterId == chapterId) restore.pendingChapterId = null
        }
    }
}

internal fun WebGpuViewer.restorePagedZoomAfterDecode(
    chapterId: Long,
    targetIndex: Int,
    needed: Boolean,
    stored: WebGpuReadingPositionStore.PositionData?,
) {
    if (!needed || stored == null) {
        restoreState(this).pendingChapterId = null
        return
    }
    val restore = restoreState(this)
    val generationAtArm = restore.generation
    val anchorPage = currentPage
    scope.launch {
        try {
            if (!awaitFeatureRestoreTarget(chapterId, targetIndex, anchorPage)) return@launch
            if (restore.generation != generationAtArm) return@launch
            viewerState.getPage(0)?.let { page ->
                if (stored.zoom.isFinite()) {
                    page.scale = stored.zoom.coerceIn(page.minScale, page.maxScale)
                    if (stored.offsetX.isFinite() && stored.offsetX != 0f) {
                        page.animateTo(
                            targetX = stored.offsetX.coerceIn(page.minX(page.scale), page.maxX(page.scale)),
                            targetY = page.y,
                        )
                    }
                }
            }
            viewerState.invalidate()
        } finally {
            if (restore.pendingChapterId == chapterId) restore.pendingChapterId = null
        }
    }
}

private suspend fun WebGpuViewer.awaitFeatureRestoreTarget(
    chapterId: Long,
    targetIndex: Int,
    anchorPage: ViewerPage?,
): Boolean {
    var waited = 0
    while (waited < RESTORE_POLL_LIMIT && scope.isActive) {
        if (viewerChapters?.currChapter?.chapter?.id != chapterId) return false
        val target = currentPage as? ViewerReaderPage
        val surfaceReady = viewerState.width > 0 && viewerState.height > 0
        val targetReady = target != null &&
            target.page.chapter.chapter.id == chapterId &&
            target.page.index == targetIndex &&
            restoreTargetReady(
                continuous = isContinuous,
                decoded = target.isDecoded,
                error = target.imagePage is ErrorPage,
                pageWidth = target.imagePage.width,
                pageHeight = target.imagePage.height,
            )
        if (surfaceReady && targetReady) return currentPage === anchorPage
        delay(100)
        waited++
    }
    return false
}

internal fun WebGpuViewer.saveFeaturePosition(
    readerPage: ReaderPage? = null,
    force: Boolean = false,
) {
    // The database guard alone cannot cover this independent SharedPreferences store. Skipping the
    // write preserves the pre-incognito anchor, which is where the next ordinary open must resume.
    if (!shouldPersistReadingPosition(activity.viewModel.incognitoMode)) return
    val current = currentPage as? ViewerReaderPage ?: return
    val restore = restoreState(this)
    if (isContinuous) {
        val state = viewerState as? ImageViewerContinuousState ?: return
        val position = state.savePosition()
        // Resolve the page the viewport actually occupies, not merely the last page the Activity
        // selected. At a chapter edge those can belong to different chapters.
        val positionedPage = position.pageIndexHint.let { hint ->
            runCatching { state.getPage(hint) }.getOrNull()
        }
        val target = readerPage
            ?: (this as? WebGpuViewerContinuous)?.readerPageFor(positionedPage)
            ?: current.page
        val chapterId = target.chapter.chapter.id ?: return
        if (restore.pendingChapterId == chapterId) return
        restore.store.savePosition(
            chapterId,
            target.index,
            position.documentY,
            position.scale,
            position.offsetX,
            position.fractionWithinPage,
            force,
        )
    } else {
        val chapterId = current.page.chapter.chapter.id ?: return
        if (restore.pendingChapterId == chapterId) return
        restore.store.savePaged(chapterId, current.page.index, current.imagePage.scale, current.imagePage.x, force)
    }
}

internal fun WebGpuViewer.invalidateFeatureRestore() {
    restoreState(this).generation++
}

internal fun WebGpuViewer.destroyFeatureRestore() {
    synchronized(restoreStates) { restoreStates.remove(this) }
}
// KMK <--
