// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import eu.kanade.tachiyomi.ui.reader.loader.SourceRequeryAttempts
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuViewer.PageState
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.util.WeakHashMap

/*
 * Retrying an ErrorPage and re-querying corrupt source bytes are different operations. The former
 * may reuse a valid cache entry; the latter must evict that entry or HttpPageLoader will correctly
 * conclude that no download is needed and serve the same defect again. The loader performs eviction
 * and reset, then upstream startPageLoad owns the single replacement download and status watcher.
 */
private val sourceRequeryAttempts = WeakHashMap<WebGpuViewer, SourceRequeryAttempts>()

private fun requeryAttempts(viewer: WebGpuViewer): SourceRequeryAttempts =
    synchronized(sourceRequeryAttempts) {
        sourceRequeryAttempts.getOrPut(viewer) { SourceRequeryAttempts() }
    }

private fun requeryKey(page: ViewerReaderPage): String =
    "${page.page.chapter.chapter.id}:${page.page.index}"

/** Re-resolve a missing stream without evicting a cache entry that may still be valid. */
internal fun WebGpuViewer.requeuePageThroughLoader(page: ViewerReaderPage, reason: String): Boolean =
    reloadPageThroughLoader(page, reason, evictCachedBytes = false, bounded = false)

/** Evict suspect bytes and ask the source for one replacement, at most once per stable page key. */
internal fun WebGpuViewer.requerySuspectPage(page: ViewerReaderPage, reason: String): Boolean =
    reloadPageThroughLoader(page, reason, evictCachedBytes = true, bounded = true)

private fun WebGpuViewer.reloadPageThroughLoader(
    page: ViewerReaderPage,
    reason: String,
    evictCachedBytes: Boolean,
    bounded: Boolean,
): Boolean {
    val loader = page.page.chapter.pageLoader
    if (loader == null || loader.isRecycled || !synchronized(lock) { pageInCache(page) }) return false

    val key = requeryKey(page)
    val budget = if (bounded) requeryAttempts(this) else null
    val attempt = if (bounded) budget?.claim(key) else null
    if (bounded && attempt == null) {
        logcat(LogPriority.WARN) { "ReQuery exhausted ch=${page.page.chapter.chapter.id}/i=${page.page.index}" }
        return false
    }

    val accepted = runCatching {
        loader.reloadPageFromSource(page.page, evictCachedBytes)
    }.onFailure {
        logcat(LogPriority.WARN, it) { "ReQuery loader failed ch=${page.page.chapter.chapter.id}/i=${page.page.index}" }
    }.getOrDefault(false)
    if (!accepted) {
        if (bounded) budget?.unclaim(key)
        return false
    }

    synchronized(lock) {
        if (!pageInCache(page)) return false
        page.state = PageState.IDLE
    }
    noteFeatureSourceRequery(page)
    logcat(LogPriority.WARN) {
        "ReQuery ch=${page.page.chapter.chapter.id}/i=${page.page.index} " +
            "attempt=${attempt ?: 0} evicted=$evictCachedBytes reason=$reason"
    }
    return true
}

internal fun WebGpuViewer.destroyFeaturePageRefetch() {
    synchronized(sourceRequeryAttempts) { sourceRequeryAttempts.remove(this) }
}
// KMK <--
