package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.cache.CHAPTER_CACHE_SEGMENT_KEY_SUFFIX
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.database.models.toDomainChapter
import eu.kanade.tachiyomi.extension.reportingSourceErrorsOrNull
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import exh.source.isEhBasedSource
import exh.util.DataSaver
import exh.util.DataSaver.Companion.getImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import mihon.app.di.globalAppGraph
import mihon.core.concurrency.AppDispatchersHolder
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.PriorityBlockingQueue
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.math.min

/** Legacy cache-key suffix, retained only to clean up pages split by older builds. */
private const val SEGMENT_KEY_SUFFIX = CHAPTER_CACHE_SEGMENT_KEY_SUFFIX

/**
 * Loader used to load chapters from an online source.
 */
@OptIn(DelicateCoroutinesApi::class)
internal class HttpPageLoader(
    private val chapter: ReaderChapter,
    private val source: HttpSource,
    private val chapterCache: ChapterCache = globalAppGraph.chapterCache,
    // SY -->
    private val readerPreferences: ReaderPreferences = globalAppGraph.readerPreferences,
    private val sourcePreferences: SourcePreferences = globalAppGraph.sourcePreferences,
    // SY <--
) : PageLoader() {

    private val scope = CoroutineScope(SupervisorJob() + AppDispatchersHolder.get().readers)

    /**
     * A queue used to manage requests one by one while allowing priorities.
     */
    private val queue = PriorityBlockingQueue<PriorityPage>()

    /**
     * Serialises the download half of [internalLoadPage] per source image URL.
     *
     * Keyed on the bare source URL, not the page, so duplicate queue entries for one image collapse
     * onto a single fetch. Bounded by the chapter's page count and
     * dropped with the loader; the loader serves one chapter and is recreated per chapter.
     *
     * A [Semaphore] rather than a monitor: the download is a suspending call, and
     * [kotlinx.coroutines] forbids a suspension point inside `synchronized` - a monitor cannot be
     * held across one, because the coroutine may resume on a different thread. Acquiring *before*
     * the `try` is deliberate: a cancelled `acquire` must not release a permit it never took.
     */
    private val downloadLocks = ConcurrentHashMap<String, Semaphore>()

    private fun downloadLockFor(imageUrl: String): Semaphore =
        downloadLocks.getOrPut(imageUrl) { Semaphore(1) }

    private val preloadSize = /* SY --> */ readerPreferences.preloadSize().get() // SY <--

    // SY -->
    private val dataSaver = DataSaver(source, sourcePreferences)
    // SY <--

    init {
        // EXH -->
        repeat(readerPreferences.readerThreads().get()) {
            // EXH <--
            scope.launchIO {
                flow {
                    while (true) {
                        emit(runInterruptible { queue.take() }.page)
                    }
                }
                    .filter { it.status == Page.State.Queue }
                    .collect(::internalLoadPage)
            }
            // EXH -->
        }
        // EXH <--
    }

    override var isLocal: Boolean = false

    /**
     * Returns the page list for a chapter. It tries to return the page list from the local cache,
     * otherwise fallbacks to network.
     */
    override suspend fun getPages(): List<ReaderPage> {
        val pages = try {
            chapterCache.getPageListFromCache(chapter.chapter.toDomainChapter()!!)
        } catch (e: Throwable) {
            if (e is CancellationException) {
                throw e
            }
            // KMK -->
            reportingSourceErrorsOrNull(source) { source.getPageList(chapter.chapter) }.orEmpty()
            // KMK <--
        }
        // SY -->
        val rp = pages.mapIndexed { index, page ->
            // Don't trust sources and use our own indexing
            ReaderPage(index, page.url, page.imageUrl)
        }
        if (readerPreferences.aggressivePageLoading().get()) {
            rp.forEach {
                if (it.status == Page.State.Queue) {
                    queue.offer(PriorityPage(it, 0))
                }
            }
        }
        return rp
        // SY <--
    }

    /**
     * Loads a page through the queue. Handles re-enqueueing pages if they were evicted from the cache.
     */
    override suspend fun loadPage(page: ReaderPage) = withIOContext {
        val imageUrl = page.imageUrl

        // Check if the image has been deleted
        if (page.status == Page.State.Ready && imageUrl != null && !chapterCache.isImageInCache(imageUrl)) {
            page.status = Page.State.Queue
        }

        // Automatically retry failed pages when subscribed to this page
        if (page.status is Page.State.Error) {
            page.status = Page.State.Queue
        }

        val queuedPages = mutableListOf<PriorityPage>()
        if (page.status == Page.State.Queue) {
            queuedPages += PriorityPage(page, 1).also { queue.offer(it) }
        }
        queuedPages += preloadNextPages(page, preloadSize)

        suspendCancellableCoroutine<Nothing> { continuation ->
            continuation.invokeOnCancellation {
                queuedPages.forEach {
                    if (it.page.status == Page.State.Queue) {
                        queue.remove(it)
                    }
                }
            }
        }
    }

    /**
     * Drops a cached source image URL so the next load resolves it from the source again.
     *
     * E-H based sources mint a fresh URL per request, so a retry that kept the old one can re-fetch
     * a link that has since expired. Deliberately loader-side and shared by every retry entry point:
     * doing it at the call site means each one has to remember, and one that does not silently loses
     * the refresh.
     */
    private fun refreshImageUrl(page: ReaderPage) {
        if (source.isEhBasedSource()) {
            page.imageUrl = null
        }
    }

    /**
     * Retries a page. This method is only called from user interaction on the viewer.
     */
    override fun retryPage(page: ReaderPage) {
        refreshImageUrl(page)

        // KMK --> Reset anything not already queued, not only Error.
        //
        // Both branches below only act on a queued page (boostPage checks `status == Queue`, and
        // the loader's collector filters on it), so offering a page that is still Ready queued work
        // that was then discarded. Resetting the state lets a cache miss fetch the whole image again.
        // KMK <--
        if (page.status != Page.State.Queue) {
            page.status = Page.State.Queue
        }

        if (readerPreferences.readerInstantRetry().get()) { // EXH <--
            boostPage(page)
        } else {
            // EXH <--
            queue.offer(PriorityPage(page, 2))
        }
    }

    // KMK -->
    /**
     * Implements the source-requery half of WebGPU decode recovery. Unlike [retryPage], the corrupt
     * path evicts the cached bytes (plus any legacy split artifacts) before resetting the page; a
     * cache hit would otherwise hand the decoder the same defective bytes forever. The viewer calls loadPage next,
     * so this deliberately does not offer the page to this loader's queue a second time.
     */
    override fun reloadPageFromSource(page: ReaderPage, evictCachedBytes: Boolean): Boolean {
        if (isRecycled) return false
        if (evictCachedBytes) {
            sourceRequeryCacheKeys(page.imageUrl).forEach(chapterCache::removeImageFromCache)
        }
        // An EH URL may have expired as well as produced bad bytes. Eviction above is still the
        // essential step; this merely lets those sources mint a replacement URL on the next load.
        if (evictCachedBytes) refreshImageUrl(page)
        page.stream = null
        page.downloadStream?.finish()
        page.downloadStream = null
        page.status = Page.State.Queue
        return true
    }
    // KMK <--

    override fun recycle() {
        super.recycle()
        scope.cancel()
        queue.clear()

        // Cache current page list progress for online chapters to allow a faster reopen
        chapter.pages?.let { pages ->
            launchIO {
                try {
                    // Convert to pages without reader information. Page lists stay dense and whole:
                    // large-image tiling belongs to the decoder/renderer, not the source model.
                    val pagesToSave = pages.map { Page(it.index, it.url, it.imageUrl) }
                    chapterCache.putPageListToCache(chapter.chapter.toDomainChapter()!!, pagesToSave)
                } catch (e: Throwable) {
                    if (e is CancellationException) {
                        throw e
                    }
                }
            }
        }
    }

    /**
     * Preloads the given [amount] of pages after the [currentPage] with a lower priority.
     *
     * @return a list of [PriorityPage] that were added to the [queue]
     */
    private fun preloadNextPages(currentPage: ReaderPage, amount: Int): List<PriorityPage> {
        val pages = currentPage.chapter.pages ?: return emptyList()
        val position = currentPage.chapter.positionOf(currentPage)
        if (position < 0) return emptyList()

        return pages
            .subList(position + 1, min(position + 1 + amount, pages.size))
            .mapNotNull {
                if (it.status == Page.State.Queue) {
                    PriorityPage(it, 0).apply { queue.offer(this) }
                } else {
                    null
                }
            }
    }

    /**
     * Loads the page, retrieving the image URL and downloading the image if necessary.
     * Downloaded images are stored in the chapter cache.
     *
     * @param page the page whose source image has to be downloaded.
     */
    private suspend fun internalLoadPage(page: ReaderPage) {
        try {
            if (page.imageUrl.isNullOrEmpty()) {
                page.status = Page.State.LoadPage
                page.imageUrl = source.getImageUrl(page)
            }
            // Older builds could persist a derived segment key. Normalize it back to the whole
            // source image; current page lists never split large images.
            val imageUrl = page.imageUrl!!.substringBefore(SEGMENT_KEY_SUFFIX)
            page.imageUrl = imageUrl

            if (!chapterCache.isImageInCache(imageUrl)) {
                // Serialised per source image, because the queue admits the same page twice by
                // construction and readerThreads workers drain it concurrently. preloadNextPages
                // runs inside every loadPage, so page N offers N+1..N+k and page N+1 offers
                // N+2..N+1+k - every page from the third onward is queued at least twice, and
                // two workers both reading "not in cache" both fetch it. That doubles a chapter's
                // traffic on its own, and on a rate-limited or fragile source it is the amplifier
                // behind the retry paths offering yet more duplicates. Re-checking inside the lock
                // turns the loser into the no-op the duplicate was for: it falls through to the
                // stream assignment it was always going to do.
                val lock = downloadLockFor(imageUrl)
                lock.acquire()
                try {
                    if (!chapterCache.isImageInCache(imageUrl)) {
                        page.imageUrl = imageUrl
                        val live = synchronized(page) {
                            page.status = Page.State.DownloadImage
                            page.downloadStream
                        }
                        try {
                            val imageResponse = source.getImage(page, dataSaver)
                            chapterCache.putImageToCache(imageUrl, imageResponse, live)
                                .also { live?.finish() }
                        } catch (e: Throwable) {
                            live?.finish(e)
                            throw e
                        }
                    }
                } finally {
                    lock.release()
                }
            }

            // A cache hit can race a newly attached stream too. In either case the whole-file
            // decoder now owns the page; leaving a finished live stream attached would keep its
            // reader waiting for bytes that no producer will ever append.
            page.downloadStream?.finish()
            page.downloadStream = null

            page.stream = { chapterCache.getImageFile(imageUrl).inputStream() }
            page.status = Page.State.Ready
        } catch (e: Throwable) {
            page.downloadStream = null
            page.status = Page.State.Error(e)
            if (e is CancellationException) {
                throw e
            }
        }
    }

    // EXH -->
    fun boostPage(page: ReaderPage) {
        // Same refresh retryPage does: callers reach this one directly for the page on screen, and
        // without it an E-H retry through this path kept a URL that may have expired.
        refreshImageUrl(page)
        if (page.status == Page.State.Queue) {
            scope.launchIO {
                loadPage(page)
            }
        }
    }
    // EXH <--
}

/**
 * Data class used to keep ordering of pages in order to maintain priority.
 */
@OptIn(ExperimentalAtomicApi::class)
private class PriorityPage(
    val page: ReaderPage,
    val priority: Int,
) : Comparable<PriorityPage> {
    companion object {
        private val idGenerator = AtomicInt(0)
    }

    private val identifier = idGenerator.incrementAndFetch()

    override fun compareTo(other: PriorityPage): Int {
        val p = other.priority.compareTo(priority)
        return if (p != 0) p else identifier.compareTo(other.identifier)
    }
}
