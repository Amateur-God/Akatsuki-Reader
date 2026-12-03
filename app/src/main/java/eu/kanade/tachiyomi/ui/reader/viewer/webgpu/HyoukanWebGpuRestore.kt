// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState.ContinuousPosition
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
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
    val chapterId = chapters.currChapter.chapter.id ?: return
    val pages = chapters.currChapter.pages ?: return
    val target = pages.getOrNull(chapters.currChapter.requestedPage.coerceIn(0, pages.lastIndex)) ?: return
    val stored = state.store.load(chapterId) ?: return
    state.pendingChapterId = chapterId
    if (isContinuous) {
        restoreContinuousAfterDecode(chapterId, target.index, stored)
    } else {
        restorePagedZoomAfterDecode(
            chapterId,
            target.index,
            needed = stored.zoom != 1f || stored.offsetX != 0f,
            stored = stored,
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
            (target.isDecoded || target.imagePage is ErrorPage)
        if (surfaceReady && targetReady) return currentPage === anchorPage
        delay(100)
        waited++
    }
    return false
}

internal fun WebGpuViewer.saveFeaturePosition() {
    val page = currentPage as? ViewerReaderPage ?: return
    val chapterId = page.page.chapter.chapter.id ?: return
    val restore = restoreState(this)
    if (restore.pendingChapterId == chapterId) return
    if (isContinuous) {
        val state = viewerState as? ImageViewerContinuousState ?: return
        val position = state.savePosition()
        restore.store.savePosition(
            chapterId,
            page.page.index,
            position.documentY,
            position.scale,
            position.offsetX,
            position.fractionWithinPage,
        )
    } else {
        restore.store.savePaged(chapterId, page.page.index, page.imagePage.scale, page.imagePage.x)
    }
}

internal fun WebGpuViewer.invalidateFeatureRestore() {
    restoreState(this).generation++
}

internal fun WebGpuViewer.destroyFeatureRestore() {
    synchronized(restoreStates) { restoreStates.remove(this) }
}
// KMK <--
