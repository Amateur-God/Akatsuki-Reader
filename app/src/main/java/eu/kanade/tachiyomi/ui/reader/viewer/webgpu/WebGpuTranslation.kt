// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import android.graphics.BitmapFactory
import ca.mpreg.webgpuviewer.renderer.Image
import ca.mpreg.webgpuviewer.renderer.Image.Companion.invoke
import ca.mpreg.webgpuviewer.viewer.ImagePage
import eu.kanade.tachiyomi.ui.reader.viewer.mtlAllowedForMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import mtl.sched.PageOutcome
import java.nio.ByteBuffer

private val translationSemaphore = Semaphore(2)

/**
 * Post-decode MTL extension. The original remains owned by Mihon's page cache; this layer owns only
 * the baked translation and selects either image at composition time. That keeps compare mode and
 * eviction from replacing the upstream page behind its back.
 */
internal fun WebGpuViewer.scheduleTranslation(page: ViewerReaderPage, sourceBytes: ByteArray) {
    if (!mtlAllowedForMode(isContinuous)) return
    val manager = HyoukanWebGpuRuntime.translationManager(this) ?: return
    if (sourceBytes.size !in 1..32 * 1024 * 1024) return
    if (!manager.isEnabled() || manager.isGated()) return
    val mangaId = page.page.chapter.chapter.manga_id
        ?: viewerChapters?.currChapter?.chapter?.manga_id
        ?: 0L
    if (!manager.isPerMangaEnabled(mangaId)) return

    val chapterId = page.page.chapter.chapter.id ?: 0L
    val pageIndex = page.page.index
    val state = HyoukanWebGpuRuntime.translationState(page, this)
    val requestId = synchronized(lock) { ++state.generation }
    manager.setChapterTotalPages(mangaId, chapterId, page.page.chapter.pages?.size ?: 0)

    scope.launch(Dispatchers.Default) {
        var candidate: ImagePage.ImageSingle? = null
        var adopted = false
        try {
            val outcome = translationSemaphore.withPermit {
                manager.translatePage(
                    mangaId = mangaId,
                    chapterId = chapterId,
                    imageBytes = sourceBytes,
                    pageIndex = pageIndex,
                ).await()
            }
            val translatedBytes = when (outcome) {
                is PageOutcome.Done -> outcome.imageBytes
                is PageOutcome.Cached -> outcome.imageBytes
                else -> null
            } ?: return@launch
            val bitmap = BitmapFactory.decodeByteArray(translatedBytes, 0, translatedBytes.size)
                ?: return@launch
            try {
                val image = Image(
                    ByteBuffer.allocateDirect(bitmap.width * bitmap.height * 4).apply {
                        bitmap.copyPixelsToBuffer(this)
                        rewind()
                    },
                    bitmap.width,
                    bitmap.height,
                    createMipMaps = true,
                    backgroundColor = if (general.automaticBackground) null else readerBackgroundColor(),
                )
                candidate = ImagePage.ImageSingle(image)
                val translated = candidate
                adopted = synchronized(lock) {
                    val current = page.imagePage as? ImagePage.ImageSingle
                    val valid = pageInCache(page) && state.generation == requestId &&
                        current != null && !current.destroyed
                    if (valid && translated != null) {
                        if (state.original !== current) {
                            state.original?.takeIf { it !== current }?.let(::safeTranslationCleanup)
                            state.original = current
                        }
                        state.translated?.takeIf { it !== translated }?.let(::safeTranslationCleanup)
                        state.translated = translated
                        invalidateTranslationSpreads(page)
                        if (page.spreadPosition == WebGpuViewer.SpreadPosition.SINGLE) {
                            if (!applyWideZoomIfNeeded(translated)) applyFitModeAnchor(translated)
                        }
                        viewerState.invalidate()
                    }
                    valid
                }
            } finally {
                bitmap.recycle()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Translation is optional; a failed provider must not fail the decoded source page.
        } finally {
            if (!adopted) candidate?.let(::safeTranslationCleanup)
        }
    }
}

private fun safeTranslationCleanup(page: ImagePage) {
    runCatching { page.cleanup() }
}

private fun WebGpuViewer.invalidateTranslationSpreads(page: ViewerReaderPage) {
    replaceSpreadPage(page, null)
    // Cached neighbours only: they are the only ones that can hold a spread over this page, and
    // page.prev/next would create and evict pages and start chapter preloads as a side effect -
    // this runs under the adoption lock and on every presentation change.
    val chapterId = page.page.chapter.chapter.id
    val index = page.page.index
    cachedReaderPage(chapterId, index - 1)?.let { replaceSpreadPage(it, null) }
    cachedReaderPage(chapterId, index + 1)?.let { replaceSpreadPage(it, null) }
}

/** Selects the translated image, or the original when compare mode is enabled. */
internal fun WebGpuViewer.displayTranslationPage(
    page: ViewerReaderPage,
    original: ImagePage,
): ImagePage {
    val state = HyoukanWebGpuRuntime.translationStateOrNull(page) ?: return original
    return if (readerPreferences.webgpuCompareTranslation().get()) {
        state.original?.takeUnless { it.destroyed } ?: original
    } else {
        state.translated?.takeUnless { it.destroyed } ?: original
    }
}

internal fun WebGpuViewer.applyTranslationCompare() {
    HyoukanWebGpuRuntime.translationPages(this).forEach { invalidateTranslationSpreads(it) }
    viewerState.invalidate()
}

internal fun WebGpuViewer.onTranslationImageCleanup(image: ImagePage) {
    HyoukanWebGpuRuntime.onImageCleanup(this, image).forEach(::safeTranslationCleanup)
}

internal fun WebGpuViewer.onTranslationViewerDestroyed() {
    HyoukanWebGpuRuntime.removeViewerTranslations(this).forEach { state ->
        state.translated?.let(::safeTranslationCleanup)
    }
}

internal fun ViewerReaderPage.sourceBytes(): ByteArray = try {
    page.stream?.invoke()?.use { it.readBytes() } ?: ByteArray(0)
} catch (_: Exception) {
    ByteArray(0)
}
// KMK <--
