// KMK --> Preserve reviewed hook islands around imports; keep their contents manually sorted.
@file:Suppress("ktlint:standard:import-ordering")
// KMK <--

package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import android.content.Context
// KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
import android.graphics.PointF
// KMK <--
import android.graphics.Rect
import android.os.SystemClock
// KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
// KMK <--
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
// KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
import androidx.compose.ui.platform.ComposeView
// KMK <--
import ca.mpreg.imagedecoder.ImageDecoder
// KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
import ca.mpreg.webgpuviewer.ImageUtil
// KMK <--
import ca.mpreg.webgpuviewer.closeTo
import ca.mpreg.webgpuviewer.renderer.GainmapInput
import ca.mpreg.webgpuviewer.renderer.Image
import ca.mpreg.webgpuviewer.renderer.ImageFilterWgsl
import ca.mpreg.webgpuviewer.renderer.Sampler
// KMK --> Device generation and PowerVR upload pacing diagnostics.
import ca.mpreg.webgpuviewer.renderer.WebGpuRenderer
// KMK <--
import ca.mpreg.webgpuviewer.transition.TransitionBasic
import ca.mpreg.webgpuviewer.transition.TransitionCube
import ca.mpreg.webgpuviewer.transition.TransitionCubeOuter
import ca.mpreg.webgpuviewer.transition.TransitionFade
import ca.mpreg.webgpuviewer.transition.TransitionFadeWhite
import ca.mpreg.webgpuviewer.transition.TransitionFlip
import ca.mpreg.webgpuviewer.transition.TransitionFlipLeft
import ca.mpreg.webgpuviewer.transition.TransitionFlipRight
import ca.mpreg.webgpuviewer.transition.TransitionNone
import ca.mpreg.webgpuviewer.transition.TransitionSphere
import ca.mpreg.webgpuviewer.transition.TransitionStackDown
import ca.mpreg.webgpuviewer.transition.TransitionStackLeft
import ca.mpreg.webgpuviewer.transition.TransitionStackRight
import ca.mpreg.webgpuviewer.transition.TransitionStackUp
import ca.mpreg.webgpuviewer.viewer.AnimationFrame
import ca.mpreg.webgpuviewer.viewer.ImagePage
import ca.mpreg.webgpuviewer.viewer.ImageViewer
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import ca.mpreg.webgpuviewer.viewer.ImageViewerState
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.loader.HttpPageLoader
import eu.kanade.tachiyomi.ui.reader.model.DownloadStream
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
// KMK --> Existing reader navigation-overlay bridge.
import eu.kanade.tachiyomi.ui.reader.navigationOverlayRequest
// KMK <--
import eu.kanade.tachiyomi.ui.reader.setting.GeneralSettings
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences.TransitionAnimation
// KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
// KMK <--
import eu.kanade.tachiyomi.ui.reader.viewer.LongStripSettings
import eu.kanade.tachiyomi.ui.reader.viewer.PagedSettings
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView.ZoomStartPosition
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
// KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigationAction
// KMK <--
import eu.kanade.tachiyomi.ui.reader.viewer.collectChanges
import eu.kanade.tachiyomi.ui.reader.viewer.mouseWheelPaging
// KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
import eu.kanade.tachiyomi.ui.reader.viewer.navigation.LNavigation
import eu.kanade.tachiyomi.ui.reader.viewer.navigation.RightAndLeftNavigation
// KMK <--
import eu.kanade.tachiyomi.ui.reader.viewer.position
import eu.kanade.tachiyomi.util.system.createReaderThemeContext
import eu.kanade.tachiyomi.util.system.readerBackgroundColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.app.di.appGraph
import tachiyomi.core.common.util.system.logcat
// KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
import java.io.ByteArrayInputStream
// KMK <--
import java.io.FilterInputStream
// KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
import java.io.IOException
// KMK <--
import java.lang.ref.WeakReference
import java.util.TreeSet
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds

private const val STREAM_CHUNK = 1 shl 18

/** Longest a streaming feed waits before rechecking that the page is still wanted. */
private const val STREAM_WAIT_MS = 1000L

/** Least time between feeds, so a trickle of small reads decodes and uploads in batches. */
private const val STREAM_BATCH_MS = 33L

private const val RETUNE_DELAY_MS = 150L

open class WebGpuViewer(
    val activity: ReaderActivity,
    val isReversed: Boolean,
    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    override val isVertical: Boolean,
    // KMK <--
    val viewerState: ImageViewerState = ImageViewerState(isVertical = isVertical, isReversed = isReversed),
) : Viewer {

    // KMK --> Transient Activity-owned controls; shared preferences use WebGpuSettingsBridge.
    val config = HyoukanWebGpuConfig()
    // KMK <--

    open val isContinuous: Boolean = false

    /** Resolved once: render() asks per frame, and createReaderThemeContext builds a Resources. */
    @Volatile
    private var cachedBackgroundColor: Int? = null

    internal fun readerBackgroundColor(): Int =
        cachedBackgroundColor ?: activity.baseContext.readerBackgroundColor(general.theme)
            .also { cachedBackgroundColor = it }

    @Volatile
    private var cachedThemedContext: Context? = null

    /** The reader's night mode rather than the app's - see [ReaderComposePage]. */
    internal val readerThemedContext: Context
        get() = cachedThemedContext ?: activity.createReaderThemeContext().also { cachedThemedContext = it }

    val downloadManager by lazy { activity.appGraph.downloadManager }

    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    internal val scope = MainScope()
    // KMK <--

    // Dedicated thread for decode worker to avoid blocking Dispatchers.Default pool
    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    private val decodeExecutor = Executors.newFixedThreadPool(2) { r ->
        // KMK <--
        Thread(r, "WebGpuViewer-Decode").apply { isDaemon = true }
    }
    private val decodeDispatcher = decodeExecutor.asCoroutineDispatcher()

    // Streaming decodes block on the network.
    private val streamExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "WebGpuViewer-Stream").apply { isDaemon = true }
    }
    private val streamDispatcher = streamExecutor.asCoroutineDispatcher()

    // Animations decode as they play, a few at a time, apart from page decodes.
    private val animationDispatcher = Dispatchers.Default.limitedParallelism(2)

    // Guards pageCache, decodeQueue, deferredCleanup and chapterPreloadsInFlight.
    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    internal val lock = Object()
    // KMK <--

    /** Without it the worker parks in [lock].wait() after [destroy], keeping the activity alive. */
    @Volatile
    private var destroyed = false

    private val pageCache = LinkedHashMap<PageKey, ViewerPage>()

    // Processed LIFO - last added is highest priority.
    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    private val decodeQueue = PriorityDecodeQueue<ViewerReaderPage> {
        "ch=${it.page.chapter.chapter.id}/i=${it.page.index}"
    }

    internal fun featureDecodeQueueDepth(): Int = synchronized(lock) { decodeQueue.size }
    // KMK <--

    // Each page's loader.loadPage call, which suspends until cancelled; cancelling drops its
    // still-queued downloads from the loader. Under [lock].
    private val loadJobs = HashMap<PageKey, Job>()

    // Each page's status watcher, from startPageLoad. Under [lock].
    private val watchJobs = HashMap<PageKey, Job>()

    /**
     * Indices of the pages that take a spread to themselves, by chapter - see [spreadStartIndex].
     * Outlives [pageCache]: every page after one of these depends on it, long since evicted.
     */
    private val loneIndices = HashMap<Long?, TreeSet<Int>>()

    /** Chapters [preloadChapterThenRetry] is already waiting on, by id. */
    private val chapterPreloadsInFlight = HashSet<Long?>()

    /**
     * Which side of a dual-page spread a [ViewerReaderPage] belongs on - app-level bookkeeping
     * for [getSpreadAnchor]/[buildSpreadPage], independent of the decoded image itself.
     */
    internal enum class SpreadPosition { LEFT, RIGHT, SINGLE }

    /** Above this, an untagged page is a spread already, not half of one. */
    private val wideAspect = 1.2f

    /** How far two untagged pages' aspect ratios may differ and still pair. */
    private val pairAspectTolerance = 0.1f

    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    internal sealed class PageKey {
        // KMK <--
        data class Reader(val chapterId: Long?, val index: Int) : PageKey()
        data class Transition(val prevId: Long?, val nextId: Long?) : PageKey()
    }

    private fun pageKey(page: ViewerPage): PageKey = when (page) {
        is ViewerReaderPage -> PageKey.Reader(page.page.chapter.chapter.id, page.page.index)
        is ViewerTransitionPage -> PageKey.Transition(page.prevChapter?.chapter?.id, page.nextChapter?.chapter?.id)
        else -> PageKey.Transition(null, null)
    }

    private fun findInCache(key: PageKey): ViewerPage? = pageCache[key]

    protected fun viewerPageFor(imagePage: ImagePage): ViewerPage? = synchronized(lock) {
        pageCache.values.firstOrNull { it.imagePage === imagePage }
    }

    /** Check if a page is in the cache by identity. O(1) via key lookup. */
    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    internal fun pageInCache(page: ViewerPage): Boolean = pageCache[pageKey(page)] === page
    // KMK <--

    // KMK --> Cache lookup without the navigation side effects of prev/next, which creates pages,
    // evicts others and starts chapter preloads. Null when that neighbour is not cached; only a
    // cached neighbour can hold a spread over the page being asked about.
    internal fun cachedReaderPage(chapterId: Long?, index: Int): ViewerReaderPage? = synchronized(lock) {
        pageCache[PageKey.Reader(chapterId, index)] as? ViewerReaderPage
    }
    // KMK <--

    /**
     * Queue a page for decoding if not already queued/loading/decoded.
     * If prioritize=true and page is already queued, moves it to front.
     * Must be called while holding lock.
     */
    private fun queueForDecode(page: ViewerReaderPage, prioritize: Boolean = false) {
        // Already has a decoded image
        if (page.isDecoded) return

        when (page.state) {
            PageState.IDLE -> {
                page.state = PageState.QUEUED
                // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                decodeQueue.enqueue(page, decodePriorityOf(page, prioritize), prioritize)
                lock.notifyAll()
                // KMK <--
            }

            PageState.QUEUED -> {
                // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                if (prioritize) decodeQueue.enqueue(page, decodePriorityOf(page, true), true)
                // KMK <--
            }

            PageState.LOADING, PageState.DECODING -> {}
        }
    }

    init {
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        repeat(decodeParallelismFor(memoryBudget.deviceTier, memoryBudget.budget().pressure)) {
            scope.launch(decodeDispatcher) {
                try {
                    while (!destroyed) {
                        // Popped, vetted and marked under one acquisition - no window for an eviction.
                        val page = synchronized(lock) {
                            while (decodeQueue.isEmpty()) {
                                if (destroyed) return@launch
                                lock.wait()
                            }
                            val candidate = decodeQueue.pop() ?: return@synchronized null
                            if (pageInCache(candidate) && !candidate.isDecoded) {
                                candidate.apply { state = PageState.DECODING }
                            } else {
                                if (pageInCache(candidate)) candidate.state = PageState.IDLE
                                null
                            }
                        } ?: continue

                        try {
                            decodeReaderPage(page)
                        } catch (e: CancellationException) {
                            // Caught below, the loop would park in wait() on a dead scope.
                            throw e
                        } catch (e: Throwable) {
                            if (e !is Exception && e !is OutOfMemoryError) throw e
                            logcat(LogPriority.ERROR, e) { "decodeReaderPage: ${e.message}" }
                            synchronized(lock) {
                                if (pageInCache(page) && !page.isDecoded && !page.imagePage.destroyed) {
                                    val oldImagePage = page.imagePage
                                    page.imagePage = ErrorPage(this@WebGpuViewer, page, e)
                                    page.preview = null
                                    page.state = PageState.IDLE
                                    cleanupImage(oldImagePage)
                                    page.imagePage.invalidate()
                                } else {
                                    if (pageInCache(page)) page.state = PageState.IDLE
                                }
                            }
                        }
                    }
                } catch (_: InterruptedException) {
                    // destroy()'s shutdownNow, out of lock.wait().
                } catch (_: CancellationException) {
                    // Scope cancelled with the viewer.
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Decode worker died" }
                }
            }
            // KMK <--
        }
    }

    // KMK --> Keep Mihon's immutable settings API without migrating the rest of the Activity.
    internal val readerPreferences = activity.appGraph.readerPreferences

    private var forceNavigationOverlay = readerPreferences.showNavigationOverlayNewUser().get().also { show ->
        if (show) readerPreferences.showNavigationOverlayNewUser().set(false)
    }

    internal val settingsViewModel = WebGpuSettingsBridge(
        preferences = readerPreferences,
        scope = scope,
        continuous = isContinuous,
        continuousVertical = activity.viewModel.getMangaReadingMode(resolveDefault = true) ==
            ReadingMode.CONTINUOUS_VERTICAL.flagValue,
    )
    // KMK <--

    /**
     * Settings every paged viewer uses, like scale mode on images or tap zones, which the long strip uses too.
     */
    val paged: PagedSettings
        get() = settingsViewModel.paged.value

    /**
     * Settings every long strip viewer uses, like crop image borders.
     */
    val longStrip: LongStripSettings
        get() = settingsViewModel.longStrip.value

    /**
     * Settings only the paged WebGPU viewers use, like page transitions, which the long strip uses too.
     */
    val webgpuPaged: WebGpuPagedSettings
        get() = settingsViewModel.webgpuPaged.value

    /**
     * Settings only the long strip WebGPU viewer uses, like the page gap.
     */
    val webgpuLongStrip: WebGpuLongStripSettings
        get() = settingsViewModel.webgpuLongStrip.value

    /**
     * Settings shared by every viewer, like allow taps.
     */
    val general: GeneralSettings
        get() = settingsViewModel.general.value

    val imageZoomType: ZoomStartPosition
        get() = paged.page.zoomStart.position(
            auto = if (isReversed) ZoomStartPosition.RIGHT else ZoomStartPosition.LEFT,
        )

    // KMK --> Resolved per mode by WebGpuSettingsBridge, including Hyoukan's webtoon tap zones.
    private val navigation: ViewerNavigation
        get() = paged.navigation.navigator(isReversed) { inverted, reversed ->
            if (isVertical) {
                LNavigation(inverted, reversed)
            } else {
                RightAndLeftNavigation(inverted, reversed)
            }
        }

    private fun updateNavigationOverlay() {
        val request = navigationOverlayRequest(
            showOnStart = general.navigationOverlayOnStart,
            force = forceNavigationOverlay,
        )
        forceNavigationOverlay = request.remainingForce
        activity.binding.navigationOverlay.setNavigation(navigation, request.show)
    }
    // KMK <--

    // Read from the render and decode threads, via the prevChapter/nextChapter getters.
    @Volatile
    var viewerChapters: ViewerChapters? = null

    val pages: List<ReaderPage>? get() = (currentPage as? ViewerReaderPage)?.page?.chapter?.pages

    @Volatile
    var currentPage: ViewerPage? = null

    /**
     * What a running page turn animates away from, kept out of [evictFarthestPage]'s reach - a
     * jump preloads enough pages to evict it. Replaced by the next turn's rather than cleared.
     */
    @Volatile
    private var pinnedFromPage: ImagePage? = null

    /** True while [pinnedFromPage] is drawing [image], as itself or as a spread side. */
    private fun isPinnedImage(image: ImagePage): Boolean {
        val pinned = pinnedFromPage ?: return false
        if (pinned === image) return true
        return pinned is ImagePage.ImageSpread && (pinned.left === image || pinned.right === image)
    }

    /** True while [pinnedFromPage] is drawing [page]'s image, as itself or as a spread side. */
    private fun isPinned(page: ViewerPage): Boolean = isPinnedImage(page.imagePage)

    /** Images swapped out while [pinnedFromPage] was still drawing them, i.e. mid page turn. */
    private val deferredCleanup = mutableListOf<ImagePage>()

    /** Cleans up [image], or defers it while [pinnedFromPage] draws it. Call under [lock]. */
    // KMK --> Placeholder replacement and translation cleanup share upstream's pin-safe ownership.
    internal fun cleanupImage(image: ImagePage) {
        if (isPinnedImage(image)) {
            deferredCleanup.add(image)
        } else {
            onFeatureImageCleanup(image)
            image.cleanup()
        }
        // KMK <--
    }

    /** Releases what [pinnedFromPage] no longer protects. Call under [lock]. */
    private fun flushDeferredCleanup() {
        val iterator = deferredCleanup.iterator()
        while (iterator.hasNext()) {
            val image = iterator.next()
            if (!isPinnedImage(image)) {
                // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                onFeatureImageCleanup(image)
                // KMK <--
                image.cleanup()
                iterator.remove()
            }
        }
    }

    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    open val preloadAhead get() = readerPreferences.webgpuPreloadAhead().get()
    open val preloadBehind get() = readerPreferences.webgpuPreloadBehind().get()
    // KMK <--

    /**
     * Everything [preloadPages] reaches, plus slack. Sized exactly, a chapter transition page - or
     * in dual mode a spread partner - evicts a page the next fetch asks for, and it decodes again.
     */
    open val cacheSize get() = 1 + preloadAhead + preloadBehind + if (isDualPageMode()) 3 else 1

    enum class PageState {
        IDLE,
        QUEUED,
        LOADING,
        DECODING,
    }

    /**
     * Evicts the page farthest from reference. Must be called while holding lock.
     *
     * Never evicts [reference], [keep], [currentPage] or what [pinnedFromPage] draws. Returns false
     * when nothing was evictable, so a trim loop stops instead of spinning.
     * KMK --> Other on-screen pages and LOADING/DECODING pages are protected too, including fallback.
     * KMK <--
     *
     * @param reference The page to use as reference (defaults to currentPage)
     * @param keep A page about to be handed out: evicted, it would be drawn destroyed.
     */
    private fun evictFarthestPage(reference: ViewerPage? = null, keep: ViewerPage? = null): Boolean {
        val current = reference ?: currentPage ?: return false
        val candidates = pageCache.values
            // KMK --> Residency and memory trimming share the tested protected-page predicate.
            .filter { candidate ->
                canEvictViewerPage(
                    isReference = candidate === current,
                    isKeep = candidate === keep,
                    isCurrent = candidate === currentPage,
                    isPinned = isPinned(candidate),
                    isOnScreen = candidate.imagePage.isOnScreen,
                    isInFlight = candidate.state == PageState.LOADING || candidate.state == PageState.DECODING,
                )
            }
            // KMK <--
            .toMutableSet()
        if (candidates.isEmpty()) return false

        // Read once - the getter measures the viewport.
        val reach = cacheSize

        fun findNext(page: ViewerPage): ViewerPage? = when (page) {
            is ViewerReaderPage -> {
                val chapterId = page.page.chapter.chapter.id
                val nextIndex = page.page.index + 1
                candidates.find {
                    it is ViewerReaderPage && it.page.chapter.chapter.id == chapterId && it.page.index == nextIndex
                } ?: candidates.find { it is ViewerTransitionPage && it.prevChapter?.chapter?.id == chapterId }
                    ?: page.nextChapter?.chapter?.id?.let { nextChapterId ->
                        candidates.find {
                            it is ViewerReaderPage && it.page.chapter.chapter.id == nextChapterId && it.page.index == 0
                        }
                    }
            }

            is ViewerTransitionPage -> {
                val nextChapterId = page.nextChapter?.chapter?.id
                candidates.find {
                    it is ViewerReaderPage && it.page.chapter.chapter.id == nextChapterId && it.page.index == 0
                }
            }

            else -> null
        }

        fun findPrev(page: ViewerPage): ViewerPage? = when (page) {
            is ViewerReaderPage -> {
                val chapterId = page.page.chapter.chapter.id
                val prevIndex = page.page.index - 1
                candidates.find {
                    it is ViewerReaderPage && it.page.chapter.chapter.id == chapterId && it.page.index == prevIndex
                } ?: candidates.find { it is ViewerTransitionPage && it.nextChapter?.chapter?.id == chapterId }
                    ?: page.prevChapter?.let { prevChapter ->
                        prevChapter.pages?.lastIndex?.let { lastIndex ->
                            candidates.find {
                                it is ViewerReaderPage && it.page.chapter.chapter.id == prevChapter.chapter.id &&
                                    it.page.index == lastIndex
                            }
                        }
                    }
            }

            is ViewerTransitionPage -> {
                val prevChapterId = page.prevChapter?.chapter?.id
                page.prevChapter?.pages?.lastIndex?.let { lastIndex ->
                    candidates.find {
                        it is ViewerReaderPage && it.page.chapter.chapter.id == prevChapterId &&
                            it.page.index == lastIndex
                    }
                }
            }

            else -> null
        }

        var farthest: ViewerPage? = null
        var forward: ViewerPage? = current
        var backward: ViewerPage? = current

        for (i in 0 until reach) {
            if (candidates.isEmpty()) break
            forward = forward?.let { findNext(it) }
            backward = backward?.let { findPrev(it) }
            if (forward == null && backward == null) break
            if (forward != null && candidates.remove(forward)) farthest = forward
            if (backward != null && candidates.remove(backward)) farthest = backward
        }

        val toRemove = candidates.firstOrNull() ?: farthest ?: return false

        pageCache.remove(pageKey(toRemove))
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        recordFeatureEviction(toRemove)
        (toRemove as? ViewerReaderPage)?.let {
            resetSpreadHeightRetry(it)
            it.clearSpreadSideState()
            decodeQueue.remove(it)
        }
        // KMK <--
        toRemove.state = PageState.IDLE
        // Through the pin: a decode that swapped this page's image leaves its spread unguarded.
        (toRemove as? ViewerReaderPage)?.let { replaceSpreadPage(it, null) }
        cleanupImage(toRemove.imagePage)
        return true
    }

    // KMK --> Byte-budget eviction uses the same protected-page rules as normal residency.
    /** Re-pair existing decoded images after the transient spread-shift action; no re-decode. */
    internal fun refreshSpreadPairing() {
        synchronized(lock) {
            pageCache.values.forEach {
                (it as? ViewerReaderPage)?.let { page -> replaceSpreadPage(page, null) }
            }
        }
        viewerState.invalidate()
    }

    internal fun shrinkDecodedPagesForMemory(maxBytes: Long) {
        synchronized(lock) {
            var retained = pageCache.values.sumOf { estimatedFeaturePageBytes(it.imagePage) }
            while (retained > maxBytes && evictFarthestPage()) {
                retained = pageCache.values.sumOf { estimatedFeaturePageBytes(it.imagePage) }
            }
        }
        viewerState.invalidate()
    }
    // KMK <--

    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    /** Stuck-ladder recovery; a retired shell can never accept a late native adoption. */
    internal fun recoverFeaturePage(page: ViewerReaderPage, rebuild: Boolean, requeue: Boolean) {
        synchronized(lock) {
            if (!pageInCache(page)) return
            clearFeaturePageLoad(page)
            loadJobs.remove(pageKey(page))?.cancel()
            watchJobs.remove(pageKey(page))?.cancel()
            // KMK --> A stream that is still running owns the page, so it goes with the recovery:
            // a page owned by a stream nobody waits for is a page nobody decodes.
            page.streamJob?.cancel()
            page.streaming = false
            // KMK <--
            if (rebuild) {
                pageCache.remove(pageKey(page))
                decodeQueue.remove(page)
                page.state = PageState.IDLE
                replaceSpreadPage(page, null)
                cleanupImage(page.imagePage)
                val action = recoveredPageAction(wasCurrent = currentPage === page, requeue = requeue)
                if (action.installReplacement) {
                    val replacement = getPage(page.page) as ViewerReaderPage
                    if (action.updateCurrent) currentPage = replacement
                    if (action.queue) queueForDecode(replacement, prioritize = true)
                }
            } else if (page.state != PageState.DECODING) {
                page.state = PageState.IDLE
                queueForDecode(page, prioritize = true)
            }
        }
        viewerState.invalidate()
    }
    // KMK <--

    /**
     * Gets or creates a page. Thread-safe.
     * @param referencePage The page to use as reference for eviction (defaults to currentPage)
     */
    fun getPage(page: ReaderPage, referencePage: ViewerPage? = null): ViewerPage {
        val key = PageKey.Reader(page.chapter.chapter.id, page.index)
        return synchronized(lock) {
            findInCache(key) ?: ViewerReaderPage(page).also { newPage ->
                pageCache[key] = newPage
                val limit = cacheSize
                while (pageCache.size > limit) {
                    if (!evictFarthestPage(referencePage ?: newPage, keep = newPage)) break
                }
            }
        }
    }

    fun getPage(
        prevChapter: ReaderChapter?,
        nextChapter: ReaderChapter?,
        referencePage: ViewerPage? = null,
    ): ViewerPage {
        val key = PageKey.Transition(prevChapter?.chapter?.id, nextChapter?.chapter?.id)
        return synchronized(lock) {
            findInCache(key) ?: ViewerTransitionPage(prevChapter, nextChapter).also { newPage ->
                pageCache[key] = newPage
                val limit = cacheSize
                while (pageCache.size > limit) {
                    if (!evictFarthestPage(referencePage ?: newPage, keep = newPage)) break
                }
            }
        }
    }

    /**
     * Kicks off loading [chapter] and, once its pages actually show up, re-runs
     * [preloadPages] from the current page - [ReaderActivity]'s viewModel.preload isn't
     * guaranteed to have finished loading by the time it returns, so a single immediate
     * retry can race it and silently never queue the adjacent chapter's edge page for
     * decode. Gives up after 5 seconds if the chapter never finishes loading.
     */
    private fun preloadChapterThenRetry(chapter: ReaderChapter) {
        // fetchPage reaches prev/next per frame - unguarded, each frame starts another 5s poll.
        val chapterId = chapter.chapter.id
        synchronized(lock) {
            if (!chapterPreloadsInFlight.add(chapterId)) return
        }

        scope.launch(Dispatchers.IO) {
            try {
                activity.viewModel.preload(chapter)
                repeat(25) {
                    if (chapter.state is ReaderChapter.State.Loaded) {
                        currentPage?.let { preloadPages(it) }
                        return@launch
                    }
                    delay(200.milliseconds)
                }
            } finally {
                synchronized(lock) { chapterPreloadsInFlight.remove(chapterId) }
            }
        }
    }

    abstract class ViewerPage {
        abstract val prevChapter: ReaderChapter?
        abstract val nextChapter: ReaderChapter?
        abstract val prev: ViewerPage?
        abstract val next: ViewerPage?

        @Volatile
        var state: PageState = PageState.IDLE

        @Volatile
        open var imagePage: ImagePage = ImagePage.Dummy(400, 400)

        open val isDecoded = true
    }

    inner class ViewerTransitionPage(
        override val prevChapter: ReaderChapter?,
        override val nextChapter: ReaderChapter?,
    ) : ViewerPage() {
        override var imagePage: ImagePage = TransitionPage(this@WebGpuViewer, prevChapter, nextChapter)

        override val prev: ViewerPage?
            get() = prevChapter?.pages?.lastOrNull()?.let { getPage(it, currentPage) }

        override val next: ViewerPage?
            get() = nextChapter?.pages?.firstOrNull()?.let { getPage(it, currentPage) }
    }

    inner class ViewerReaderPage(val page: ReaderPage) : ViewerPage() {
        /** Cached spread ImagePage when this page is the anchor of a dual-page spread */
        var spreadPage: ImagePage.ImageSpread? = null

        /** The side the file names, or null for none. Never a value merely derived from the index. */
        @Volatile
        internal var taggedSpreadPosition: SpreadPosition? = null

        /** The decoded image's shape, or null while this page is still a placeholder. */
        internal val aspectRatio: Float?
            get() = (imagePage as? ImagePage.ImageSingle)?.takeIf { it !is ImagePage.Compose }?.let {
                val height = it.trimHeight
                if (it.isDecoded && height > 0) it.trimWidth.toFloat() / height else null
            }

        /**
         * Which half of a spread this page is on - derived until the file tags it. Without that a
         * still-loading page stays SINGLE, never pairs, and its ring draws mid-screen; deriving it
         * live also re-decides it on a rotation in or out of dual mode.
         *
         * Untagged goes by [wideAspect] first, then [derivedSpreadPosition].
         */
        internal val spreadPosition: SpreadPosition
            get() {
                taggedSpreadPosition?.let { return it }
                if (standsAlone) return SpreadPosition.SINGLE
                return derivedSpreadPosition(page)
            }

        /** True when nothing may share this page's spread - it is one already. */
        internal val standsAlone: Boolean
            get() = taggedSpreadPosition == SpreadPosition.SINGLE || (aspectRatio ?: 0f) > wideAspect

        // KMK --> Split/header dimensions reserve the decoded page's aspect on the Compose host.
        override var imagePage: ImagePage = ProgressPage(this@WebGpuViewer, page.predictedImageSize)
        // KMK <--

        /** So a download streams once; weak, as it holds the whole download. Under [lock]. */
        internal var streamedFrom: WeakReference<DownloadStream>? = null

        /** A streaming decode owns the page. Under [lock]. */
        internal var streaming = false

        // KMK --> A stream that made no progress can hand the page to the whole-file decode.
        /** The streaming decode's job; the whole-file decode cancels it when it takes the page. Under [lock]. */
        internal var streamJob: Job? = null

        /** The streaming decode's trace, so the page can be handed over without orphaning it. Under [lock]. */
        internal var streamTrace: DecodeTrace? = null

        /** When the streaming decode last made progress, in uptime millis. Under [lock]. */
        internal var streamProgressAt = 0L
        // KMK <--

        /** Not counted by [isDecoded], and nor is the reader's chrome, which is always "decoded". */
        @Volatile
        internal var preview: ImagePage? = null

        override val isDecoded
            get() = imagePage.let {
                it !== preview && it !is ImagePage.Compose && (it as? ImagePage.ImageSingle)?.isDecoded == true
            }

        override val prevChapter: ReaderChapter?
            get() = when (page.chapter) {
                viewerChapters?.currChapter -> viewerChapters?.prevChapter
                viewerChapters?.nextChapter -> viewerChapters?.currChapter
                else -> null
            }

        override val nextChapter: ReaderChapter?
            get() = when (page.chapter) {
                viewerChapters?.currChapter -> viewerChapters?.nextChapter
                viewerChapters?.prevChapter -> viewerChapters?.currChapter
                else -> null
            }

        override val prev: ViewerPage?
            get() = page.chapter.pages?.let { pages ->
                pages.getOrNull(page.index - 1)?.let { getPage(it, currentPage) } ?: run {
                    val prevChapter = prevChapter ?: return@run getPage(null, page.chapter, currentPage)

                    if (prevChapter.state !is ReaderChapter.State.Loaded) {
                        preloadChapterThenRetry(prevChapter)
                    }

                    if (general.alwaysShowChapterTransition) {
                        getPage(prevChapter, page.chapter, currentPage)
                    } else {
                        prevChapter.pages?.lastOrNull()?.let { getPage(it, currentPage) }
                    }
                }
            }

        override val next: ViewerPage?
            get() = page.chapter.pages?.let { pages ->
                pages.getOrNull(page.index + 1)?.let { getPage(it, currentPage) } ?: run {
                    val nextChapter = nextChapter ?: return@run getPage(page.chapter, null, currentPage)

                    if (nextChapter.state !is ReaderChapter.State.Loaded) {
                        preloadChapterThenRetry(nextChapter)
                    }

                    if (general.alwaysShowChapterTransition) {
                        getPage(page.chapter, nextChapter, currentPage)
                    } else {
                        nextChapter.pages?.firstOrNull()?.let { getPage(it, currentPage) }
                    }
                }
            }
    }

    /**
     * Check if dual page mode is currently active based on settings and view dimensions.
     * Dual page is never active for continuous (scrolling) viewers.
     */
    fun isDualPageMode(): Boolean {
        if (isContinuous) return false
        return when (webgpuPaged.page.dualPageView) {
            ReaderPreferences.DualPageView.NEVER -> false
            ReaderPreferences.DualPageView.ALWAYS -> true
            ReaderPreferences.DualPageView.WIDE -> {
                val width = viewerState.width
                val height = viewerState.height
                width > 0 && height > 0 && width.toFloat() / height > 1f
            }
        }
    }

    /** The half a spread opens on: right reading right-to-left, left otherwise. */
    private val anchorPosition get() = if (isReversed) SpreadPosition.RIGHT else SpreadPosition.LEFT

    private val partnerPosition get() = if (isReversed) SpreadPosition.LEFT else SpreadPosition.RIGHT

    /**
     * Which half a page falls on when nothing tags the file: alternating from its spread's start,
     * anchor then partner. SINGLE outside dual page mode, so nothing pairs while one page fills
     * the viewer.
     */
    private fun derivedSpreadPosition(page: ReaderPage): SpreadPosition {
        if (!isDualPageMode()) return SpreadPosition.SINGLE
        val offset = page.index - spreadStartIndex(page.chapter.chapter.id, page.index)
        return if (offset >= 0 && offset % 2 == 0) anchorPosition else partnerPosition
    }

    /**
     * Where the spread holding [index] starts: just past the last page before it that took one to
     * itself, so the page after a detected spread opens the next one instead of inheriting a parity
     * that page broke. Defaults to 1 - page 0 is the cover, and pairs with nothing.
     */
    private fun spreadStartIndex(chapterId: Long?, index: Int): Int {
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        val lone = synchronized(lock) { loneIndices[chapterId]?.lower(index) } ?: 0
        // KMK <--
        // KMK --> The Activity's transient shift control pairs from the cover when enabled.
        val base = if (lone == 0) 1 else lone + 1
        return if (config.shiftDoublePage) (base - 1).coerceAtLeast(0) else base
        // KMK <--
    }

    /** Registers whether [page] stands alone, for [spreadStartIndex]. Must hold [lock]. */
    private fun noteIfLone(page: ViewerReaderPage) {
        val indices = loneIndices.getOrPut(page.page.chapter.chapter.id) { TreeSet() }
        if (page.standsAlone) indices.add(page.page.index) else indices.remove(page.page.index)
    }

    /**
     * Whether these two may share a spread, beyond their positions agreeing. Both tagged is taken
     * as read; a pair resting on page order needs the same shape - halves of one sheet scan alike.
     * Undecoded pairs anyway, or a loading page draws its ring mid-screen.
     */
    private fun canPairShapes(anchor: ViewerReaderPage, partner: ViewerReaderPage): Boolean {
        if (anchor.taggedSpreadPosition != null && partner.taggedSpreadPosition != null) return true
        val a = anchor.aspectRatio ?: return true
        val b = partner.aspectRatio ?: return true
        return abs(a - b) <= pairAspectTolerance
    }

    /**
     * Get the anchor page for a spread.
     * RTL: anchor is RIGHT, for LEFT page returns previous RIGHT
     * LTR: anchor is LEFT, for RIGHT page returns previous LEFT
     */
    private fun getSpreadAnchor(page: ViewerPage): ViewerPage {
        if (!isDualPageMode()) return page
        if (page !is ViewerReaderPage) return page

        if (page.spreadPosition == partnerPosition) {
            val prev = page.prev as? ViewerReaderPage ?: return page
            if (prev.page.chapter == page.page.chapter && prev.spreadPosition == anchorPosition &&
                canPairShapes(prev, page)
            ) {
                return prev
            }
        }

        return page
    }

    /** Who [page] pairs with, or null. One verdict for [buildSpreadPage] and [progressPage]. */
    private fun spreadPartner(page: ViewerReaderPage): ViewerReaderPage? {
        if (!isDualPageMode()) return null
        if (page.spreadPosition != anchorPosition) return null
        val next = (page.next as? ViewerReaderPage)?.takeIf { it.page.chapter == page.page.chapter } ?: return null
        return next.takeIf { it.spreadPosition == partnerPosition && canPairShapes(page, it) }
    }

    /** Page to report progress for - the spread's lastmost page, not the anchor. */
    private fun progressPage(page: ViewerPage): ViewerReaderPage? {
        val readerPage = page as? ViewerReaderPage ?: return null
        return spreadPartner(readerPage) ?: readerPage
    }

    private fun buildSpreadPage(page: ViewerPage): ImagePage {
        if (page !is ViewerReaderPage) {
            return page.imagePage
        }

        if (!isDualPageMode()) {
            // KMK --> Translation/compare is selected at composition, not behind the cache's back.
            return displayFeaturePage(page, page.imagePage)
            // KMK <--
        }

        // Whatever the page is holding takes its half of the seam, decoded or not:
        // [ImagePage.ImageSpread] draws a [ImagePage.Render] side into its own half. A page left
        // out would take the whole viewport instead, hiding its partner with it.
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        val imagePage = displayFeaturePage(page, page.imagePage)
        // KMK <--

        if (page.spreadPosition == SpreadPosition.SINGLE) {
            replaceSpreadPage(page, null)
            return imagePage
        }

        // Null for a partner reaching here directly, which means no anchor before it - a lone
        // RIGHT at a chapter boundary - so it draws alone on its own side.
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        val partnerImagePage = spreadPartner(page)?.let { displayFeaturePage(it, it.imagePage) }
        // KMK <--

        // LEFT/RIGHT map directly to the spread's left/right slot - independent of reading
        // direction, which only decides which side is the anchor for pairing purposes above.
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        val naturalLeft = if (page.spreadPosition == SpreadPosition.LEFT) imagePage else partnerImagePage
        val naturalRight = if (page.spreadPosition == SpreadPosition.RIGHT) imagePage else partnerImagePage
        val left = if (readerPreferences.dualPageInvertPaged().get()) naturalRight else naturalLeft
        val right = if (readerPreferences.dualPageInvertPaged().get()) naturalLeft else naturalRight
        // KMK <--

        // Reuse existing spread if the sides match - preserves transform state
        val existing = page.spreadPage
        if (existing != null && existing.left === left && existing.right === right) {
            return existing
        }

        // Create new spread. Composes the existing page(s) directly, so either side (or both)
        // keeps animating independently via its own already-running frame loop - no copying of
        // animation state needed. The other slot is simply null when there's no partner (yet).
        val spread = ImagePage.ImageSpread(left, right)
        replaceSpreadPage(page, spread)
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        maybeScheduleSpreadHeightMatch(page, spread, spreadPartner(page))
        // KMK <--
        return spread
    }

    // KMK --> Continuous render walks share their relative navigation work.
    private val continuousPageWalk = RelativePageWalk<ViewerPage>(lock)
    // KMK <--

    init {
        // KMK --> Built-ins are idempotent; post-decode features see every upstream decode path.
        installFeatureExtensions()
        installHyoukanPresentation()
        beginFeatureDiagnostics()
        startDecodeStallWatchdog()
        startMemoryMonitor()
        // KMK <--
        viewerState.apply {
            fetchPage = fetch@{ index ->
                val current = currentPage ?: return@fetch null

                // KMK --> A continuous frame asks for 0..N in several passes. Resolve its relative
                // navigation through the measured page-walk policy instead of restarting at the
                // anchor for every index; paged spread navigation stays canonical below.
                if (isContinuous) {
                    val anchor = getSpreadAnchor(current)
                    return@fetch continuousPageWalk.resolveAndUse(
                        index = index,
                        anchor = anchor,
                        step = ::nextPage,
                        isValid = ::pageInCache,
                    ) { page ->
                        preloadPage(page, prioritize = true)
                        buildSpreadPage(page)
                    }
                }
                // KMK <--

                // For index 0, return the current spread
                if (index == 0) {
                    // KMK --> A render fetch is demand, including when no page boundary was crossed.
                    val anchor = getSpreadAnchor(current)
                    preloadPage(anchor, prioritize = true)
                    return@fetch buildSpreadPage(anchor)
                    // KMK <--
                }

                // Navigate by spreads from current
                var page = current
                val step = if (index > 0) 1 else -1
                repeat(abs(index)) {
                    page = nextPage(page, step) ?: return@fetch null
                }

                // KMK --> Zooming or a tall viewport can expose pages beyond the last preload window.
                preloadPage(page, prioritize = true)
                // KMK <--
                return@fetch buildSpreadPage(page)
            }

            onTap = { offset ->
                // KMK --> Route through this Activity's existing tap-zone navigator and error retry.
                val readerPage = currentPage as? ViewerReaderPage
                if (readerPage?.imagePage is ErrorPage) {
                    retryLoad(readerPage)
                } else {
                    when (navigation.actionOf(navigation.getAction(PointF(offset.x, offset.y)))) {
                        ViewerNavigationAction.MENU -> activity.toggleMenu()
                        ViewerNavigationAction.FORWARD -> moveForward()
                        ViewerNavigationAction.BACKWARD -> moveBackward()
                    }
                }
                // KMK <--
            }

            onLongTap = { _ ->
                if (activity.viewModel.state.value.menuVisible || general.longTapEnabled) {
                    (currentPage as? ViewerReaderPage)?.let { activity.onPageLongTap(it.page) }
                }
            }
        }

        // The pages are made with all of these, applied at first only from the WebGPU paged ones every mode reads
        settingsViewModel.general.collectChanges(scope) { old, new ->
            if (old != null && old.theme != new.theme) {
                onPageSettingsChanged()
            }
            // KMK --> Keep the existing navigation overlay in sync with the resolved navigator.
            if (old?.navigationOverlayOnStart != new.navigationOverlayOnStart) updateNavigationOverlay()
            // KMK <--
        }
        settingsViewModel.webgpuPaged.collectChanges(scope) { old, new ->
            if (old?.page != new.page) {
                onPageSettingsChanged()
            }
        }
        if (isContinuous) {
            settingsViewModel.longStrip.collectChanges(scope) { old, _ ->
                if (old != null) {
                    onPageSettingsChanged()
                }
            }
            settingsViewModel.webgpuLongStrip.collectChanges(scope) { old, new ->
                if (old != null && old.page != new.page) {
                    onPageSettingsChanged()
                }
            }
        }
        val common = if (isContinuous) {
            settingsViewModel.webgpuLongStrip.map { it.common }
        } else {
            settingsViewModel.webgpuPaged.map { it.common }
        }
        common.distinctUntilChanged().collectChanges(scope) { old, new ->
            if (old?.doubleTapGesturesDisabled != new.doubleTapGesturesDisabled) {
                viewerState.doubleTapGesturesEnabled = !new.doubleTapGesturesDisabled
            }
            if (old?.fastRenderingOnly != new.fastRenderingOnly) {
                viewerState.enableTiles = !new.fastRenderingOnly
            }
            if (old?.holdUntilFinal != new.holdUntilFinal) viewerState.holdUntilFinal = new.holdUntilFinal
            if (old?.imageFilters != new.imageFilters) imageFilters.update(new.imageFilters)
            if (old?.tileFilters != new.tileFilters) tileFilters.update(new.tileFilters)
            if (old?.upscaler != new.upscaler) upscaler.update(new.upscaler)
            if (old?.downscaler != new.downscaler) downscaler.update(new.downscaler)
        }
        settingsViewModel.paged.collectChanges(scope) { old, new ->
            if (old != null && old.page != new.page) {
                onPageSettingsChanged()
            }
            // KMK --> Includes the initial null → value emission, which installs the navigator.
            if (old?.navigation != new.navigation) updateNavigationOverlay()
            // KMK <--
        }
    }

    /**
     * Applies what the pages are made with and remakes them.
     */
    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    internal fun onPageSettingsChanged() {
        // KMK <--
        val pageSettings = webgpuPaged.page
        // A theme change comes through here.
        cachedBackgroundColor = null
        cachedThemedContext = null

        val isDual = isDualPageMode()
        viewerState.apply {
            transition = when (if (isDual) pageSettings.transitionAnimationDual else pageSettings.transitionAnimation) {
                TransitionAnimation.BASIC -> if (isVertical) TransitionBasic.Vertical else TransitionBasic
                TransitionAnimation.FLIP -> TransitionFlip
                TransitionAnimation.FLIP_LEFT -> TransitionFlipLeft
                TransitionAnimation.FLIP_RIGHT -> TransitionFlipRight
                TransitionAnimation.STACK_LEFT -> TransitionStackLeft
                TransitionAnimation.STACK_RIGHT -> TransitionStackRight
                TransitionAnimation.STACK_UP -> TransitionStackUp
                TransitionAnimation.STACK_DOWN -> TransitionStackDown
                TransitionAnimation.SPHERE -> TransitionSphere
                TransitionAnimation.CUBE_INSIDE -> TransitionCube
                TransitionAnimation.CUBE_OUTSIDE -> TransitionCubeOuter
                TransitionAnimation.FADE -> TransitionFade
                TransitionAnimation.FADE_WHITE -> TransitionFadeWhite
                TransitionAnimation.NONE -> TransitionNone
            }

            when (if (isDual) pageSettings.cutoutModeDual else pageSettings.cutoutMode) {
                ReaderPreferences.CutoutMode.IGNORE -> avoidCutout = false
                ReaderPreferences.CutoutMode.AVOID -> {
                    avoidCutout = true
                    alwaysAvoidCutout = false
                }

                ReaderPreferences.CutoutMode.SHIFT -> {
                    avoidCutout = true
                    alwaysAvoidCutout = true
                }
            }

            (this as? ImageViewerContinuousState)?.let {
                backgroundColor = readerBackgroundColor()
                homeScale = webgpuLongStrip.page.continuousMinWidth / 100f
                scale = homeScale
                cropBorders = this@WebGpuViewer.cropBorders
                minScale = if (longStrip.zoomOutDisabled) 0f else 0.1f

                (this@WebGpuViewer as? WebGpuViewerContinuous)?.let {
                    if (this@WebGpuViewer.useGap) {
                        pageGap = webgpuLongStrip.page.continuousGap / 100f
                    }
                }
            }
        }

        synchronized(lock) {
            decodeQueue.clear()
            loadJobs.values.forEach { it.cancel() }
            loadJobs.clear()
            watchJobs.values.forEach { it.cancel() }
            watchJobs.clear()
            pageCache.values.forEach {
                it.state = PageState.IDLE
                (it as? ViewerReaderPage)?.spreadPage?.let(::cleanupImage)
                cleanupImage(it.imagePage)
            }
            pageCache.clear()

            currentPage = (currentPage as? ViewerReaderPage)?.page?.let { getPage(it) }
                ?: (currentPage as? ViewerTransitionPage)?.let {
                    getPage(it.prevChapter, it.nextChapter)
                }

            currentPage?.let { preloadPages(it) }
        }

        // KMK --> Re-apply independent filters after upstream transition/theme state changes.
        applyContinuousFeatureSettings()
        applyHyoukanPresentation()
        // KMK <--
        viewerState.invalidate()
    }

    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    private val imageFilters = FilterSlot {
        viewerState.imageFilters = it
        syncArtCnnFilter()
    }
    // KMK <--
    private val tileFilters = FilterSlot { viewerState.tileFilters = it }
    private val upscaler = SamplerSlot(Sampler::catmullRom) { viewerState.upscaler = it }
    private val downscaler = SamplerSlot(Sampler::box) { viewerState.downscaler = it }

    // Main thread only.
    private inner class SamplerSlot(private val default: () -> Sampler, private val assign: (Sampler) -> Unit) {
        private var job: Job? = null

        /** [shader]'s file and the sampler read from it, at its defaults. */
        private var loaded: Pair<String, Sampler>? = null

        fun update(shader: WebGpuShader?) {
            // Else an older, slower load could land last.
            job?.cancel()
            val base = loaded?.takeIf { shader != null && it.first == shader.file }?.second
            if (shader != null && base != null) {
                // Each value rebuilds pipelines and drops the tiles; a slider sends one per step.
                job = scope.launch {
                    delay(RETUNE_DELAY_MS.milliseconds)
                    assign(WebGpuShaders.applyValues(base, shader))
                }
                return
            }
            job = scope.launch {
                // default() reads a resource.
                val (read, sampler) = withContext(Dispatchers.IO) {
                    val read = shader?.let {
                        try {
                            WebGpuShaders.loadSampler(activity, it)
                        } catch (e: Exception) {
                            logcat(LogPriority.ERROR, e) { "sampler ${it.name}" }
                            null
                        }
                    }
                    read to if (shader != null && read != null) WebGpuShaders.applyValues(read, shader) else default()
                }
                loaded = if (shader != null && read != null) shader.file to read else null
                assign(sampler)
            }
        }
    }

    // Main thread only.
    private inner class FilterSlot(private val assign: (List<ImageFilterWgsl>) -> Unit) {
        private var job: Job? = null
        private var retune: Job? = null
        private var loaded: List<Pair<WebGpuShader, ImageFilterWgsl>> = emptyList()

        fun update(shaders: List<WebGpuShader>) {
            retune?.cancel()
            if (job?.isActive != true && loaded.map { it.first.file } == shaders.map { it.file }) {
                // Each value rebuilds pipelines on the render thread; a slider sends one per step.
                retune = scope.launch {
                    delay(RETUNE_DELAY_MS.milliseconds)
                    loaded = loaded.zip(shaders) { (_, filter), shader ->
                        WebGpuShaders.applyValues(filter, shader)
                        shader to filter
                    }
                }
                return
            }
            // Else an older, slower load could land last.
            job?.cancel()
            job = scope.launch {
                val fresh = load(shaders)
                loaded = fresh
                assign(fresh.map { it.second })
            }
        }

        /** Fresh instances: one belongs to one viewer and one chain. Skips any that fail to load. */
        private suspend fun load(shaders: List<WebGpuShader>) = withContext(Dispatchers.IO) {
            shaders.mapNotNull { shader ->
                try {
                    shader to WebGpuShaders.load(activity, shader)
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "filter ${shader.name}" }
                    null
                }
            }
        }
    }

    override fun destroy() {
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        saveFeaturePosition(force = true)
        // KMK <--
        // Before the interrupt: taken mid-decode, only the flag stops the worker parking.
        destroyed = true
        scope.cancel()

        // shutdownNow interrupts the worker out of lock.wait().
        decodeExecutor.shutdownNow()
        decodeDispatcher.close()
        streamExecutor.shutdownNow()
        streamDispatcher.close()

        synchronized(lock) {
            decodeQueue.clear()
            // Nothing can still be animating, so the pin has nothing left to protect.
            pinnedFromPage = null
            pageCache.values.forEach {
                it.state = PageState.IDLE
                (it as? ViewerReaderPage)?.spreadPage?.cleanup()
                it.imagePage.cleanup()
            }
            pageCache.clear()
            deferredCleanup.forEach { it.cleanup() }
            deferredCleanup.clear()
            loneIndices.clear()
            chapterPreloadsInFlight.clear()
            lock.notifyAll()
        }
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        onFeatureViewerDestroyed()
        // KMK <--
    }

    @Composable
    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    open fun Content(modifier: Modifier) {
        Box(modifier = modifier) {
            ImageViewer(modifier = Modifier.mouseWheelPaging(this@WebGpuViewer), state = viewerState)
            HyoukanPerfHud()
        }
    }
    // KMK <--

    // KMK --> Android Viewer host seam. The rest of this fork still owns an Activity with a View
    // container and hardware input callbacks; only the WebGPU edge needs Compose hosting.
    private val androidView by lazy {
        ComposeView(activity).apply {
            setContent { Content(Modifier) }
        }
    }

    override fun getView(): View = androidView

    override fun onActivityStop() {
        saveFeaturePosition(force = true)
        setMemoryReaderActive(false)
    }

    override fun onActivityStart() {
        setMemoryReaderActive(true)
    }

    override fun onMemoryPressure() {
        applyMemoryBudget("trim")
    }

    override fun retryTranslation() {
        (currentPage as? ViewerReaderPage)?.let { page ->
            scheduleTranslation(page, page.sourceBytes())
        }
    }

    override fun moveToNext() {
        moveRight()
    }

    fun moveToPrevious() {
        moveLeft()
    }

    protected open fun moveUp() {
        moveToPrevious()
    }

    protected open fun moveDown() {
        moveToNext()
    }

    override fun handleKeyEvent(event: KeyEvent): Boolean {
        val isUp = event.action == KeyEvent.ACTION_UP
        val ctrlPressed = event.metaState.and(KeyEvent.META_CTRL_ON) > 0
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (!general.volumeKeysEnabled || activity.viewModel.state.value.menuVisible) return false
                if (isUp) if (!general.volumeKeysInverted) moveDown() else moveUp()
            }
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (!general.volumeKeysEnabled || activity.viewModel.state.value.menuVisible) return false
                if (isUp) if (general.volumeKeysInverted) moveDown() else moveUp()
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (isUp) if (ctrlPressed) moveToNext() else moveRight()
            KeyEvent.KEYCODE_DPAD_LEFT -> if (isUp) if (ctrlPressed) moveToPrevious() else moveLeft()
            KeyEvent.KEYCODE_DPAD_DOWN -> if (isUp) moveDown()
            KeyEvent.KEYCODE_DPAD_UP -> if (isUp) moveUp()
            KeyEvent.KEYCODE_PAGE_DOWN -> if (isUp) moveDown()
            KeyEvent.KEYCODE_PAGE_UP -> if (isUp) moveUp()
            KeyEvent.KEYCODE_MENU -> if (isUp) activity.toggleMenu()
            else -> return false
        }
        return true
    }

    override fun handleGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.source and InputDevice.SOURCE_CLASS_POINTER != 0 &&
            event.action == MotionEvent.ACTION_SCROLL
        ) {
            if (event.getAxisValue(MotionEvent.AXIS_VSCROLL) < 0f) moveDown() else moveUp()
            return true
        }
        return false
    }

    open fun onViewerConfigurationChanged() = Unit
    // KMK <--

    private val cropBorders: Boolean
        get() = if (isContinuous) longStrip.cropBorders else paged.page.cropBorders

    /**
     * Asks the loader for [page], after whatever it was asked for before; a request replaces
     * the page's last one. Cancelling it drops the download unless it has started.
     */
    private fun requestDownload(page: ViewerReaderPage) {
        val loader = page.page.chapter.pageLoader ?: return
        // Only before the download starts, checked under the lock it starts with: nothing would feed a later one, and
        // its stream decode would wait forever
        synchronized(page.page) {
            val status = page.page.status
            if (page.page.downloadStream == null && (status == Page.State.Queue || status is Page.State.Error)) {
                page.page.downloadStream = DownloadStream()
            }
        }
        synchronized(lock) {
            loadJobs.remove(pageKey(page))?.cancel()
            // Undispatched for the HTTP loader, which queues before suspending, so requests queue in
            // order. Other loaders may work first, which mustn't happen here under the lock.
            val start = if (loader is HttpPageLoader) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT
            loadJobs[pageKey(page)] = scope.launch(Dispatchers.IO, start = start) {
                loader.loadPage(page.page)
            }
        }
    }

    /** [ErrorPage]'s Retry: back to the ring, then loaded and decoded afresh. */
    internal fun retryLoad(page: ViewerReaderPage) {
        synchronized(lock) {
            if (!pageInCache(page) || page.imagePage !is ErrorPage) return
            val old = page.imagePage
            // KMK --> Retry keeps the header-derived placeholder geometry.
            page.imagePage = ProgressPage(this, page.page.predictedImageSize)
            // KMK <--
            cleanupImage(old)
            if (page.state != PageState.LOADING) page.state = PageState.IDLE
        }
        page.page.chapter.pageLoader?.retryPage(page.page)
        // KMK --> An explicit user retry starts a fresh stuck-page ladder.
        resetFeatureStallAttempts(page)
        // KMK <--
        synchronized(lock) {
            if (pageInCache(page)) queueForDecode(page, prioritize = true)
        }
        viewerState.invalidate()
    }

    /** Downloads [page] if needed, then re-queues it for decode once ready. */
    private fun startPageLoad(page: ViewerReaderPage) {
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        publishLoadStage(page, PageStage.FETCH)
        // KMK <--
        val loader = page.page.chapter.pageLoader ?: run {
            synchronized(lock) { if (pageInCache(page)) page.state = PageState.IDLE }
            return
        }

        if (page.page.status == Page.State.Ready) {
            // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
            publishLoadStage(page, PageStage.READ)
            // KMK <--
            synchronized(lock) {
                if (pageInCache(page) && !page.isDecoded && !page.streaming) {
                    page.state = PageState.IDLE
                    queueForDecode(page, prioritize = currentPage?.let { pageKey(it) == pageKey(page) } ?: false)
                } else if (pageInCache(page)) {
                    page.state = PageState.IDLE
                }
            }
            return
        }

        synchronized(lock) {
            if (!pageInCache(page)) return
            page.state = PageState.LOADING
            // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
            publishLoadStage(page, PageStage.LOAD)
            // KMK <--
        }

        if (page.page.status == Page.State.Queue) {
            requestDownload(page)
        }

        // KMK --> Loader stalls need a deadline even when no native decode has started.
        val loadStartedAt = noteFeaturePageLoadStarted(page)
        // KMK <--
        val watch = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val downloadProgressJob = launch {
                    // KMK --> Coalesce presentation-only progress instead of recomposing per tick.
                    page.page.progressFlow.forLoadingProgress().collect { value ->
                        // KMK <--
                        // Set under the lookup's lock, or an eviction's cleanup() lands between.
                        synchronized(lock) {
                            if (!pageInCache(page)) return@collect
                            (page.imagePage as? ProgressPage)?.progress = value / 100f
                        }
                    }
                }

                page.page.statusFlow.takeWhile { state ->
                    // Evicted: stop watching, rather than holding the page until the download ends.
                    if (!synchronized(lock) { pageInCache(page) }) return@takeWhile false

                    when (state) {
                        Page.State.Queue, Page.State.LoadPage -> true
                        Page.State.DownloadImage -> {
                            page.page.downloadStream?.let { startStreamDecode(page, it) }
                            true
                        }

                        is Page.State.Error -> {
                            logcat(LogPriority.ERROR) { "Page load error: ${state.error}" }
                            false
                        }

                        Page.State.Ready -> false
                    }
                }.collect {}

                downloadProgressJob.cancel()

                synchronized(lock) {
                    val status = page.page.status
                    if (pageInCache(page) && status is Page.State.Error && !page.streaming) {
                        val old = page.imagePage
                        if (old is ProgressPage) {
                            page.imagePage = ErrorPage(this@WebGpuViewer, page, status.error)
                            cleanupImage(old)
                            viewerState.invalidate()
                        }
                    }
                    if (pageInCache(page) && page.state == PageState.LOADING) {
                        page.state = PageState.IDLE
                        if (page.page.status == Page.State.Ready && !page.isDecoded && !page.streaming) {
                            queueForDecode(
                                page,
                                prioritize = currentPage?.let { pageKey(it) == pageKey(page) } ?: false,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                // Reset or destroy; whoever cancelled has already put the state right.
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "startPageLoad error" }
                synchronized(lock) { if (pageInCache(page)) page.state = PageState.IDLE }
            } finally {
                // KMK --> Only this load token may clear the deadline, never a replacement watch's.
                noteFeaturePageLoadFinished(page, loadStartedAt)
                // KMK <--
                val self = coroutineContext[Job]
                synchronized(lock) {
                    if (watchJobs[pageKey(page)] === self) watchJobs.remove(pageKey(page))
                }
            }
        }
        synchronized(lock) {
            watchJobs.remove(pageKey(page))?.cancel()
            watchJobs[pageKey(page)] = watch
        }
        watch.start()
    }

    private suspend fun decodeReaderPage(page: ViewerReaderPage) {
        if (page.page.status != Page.State.Ready) {
            startPageLoad(page)
            return
        }

        // KMK --> Who owns the page? A healthy streaming decode keeps it, a stalled one hands it
        // over: the whole file is already complete, and waiting for a stream that will never
        // finish leaves the reader on a strip of the page. The check comes before the trace is
        // begun, because a second trace for the same page would hide the stream's own trace from
        // the watchdog - and the watchdog is what recovers a stream that stops making progress.
        val ownership = synchronized(lock) {
            val resolved = resolveDecodeOwnership(
                pageCached = pageInCache(page),
                decoded = page.isDecoded,
                streaming = page.streaming,
                nowMs = SystemClock.uptimeMillis(),
                lastProgressAtMs = page.streamProgressAt,
                sourceReady = page.page.status == Page.State.Ready,
            )
            when (resolved) {
                DecodeOwnership.WholeFile -> {
                    if (page.streaming) {
                        // The stream stopped making progress: take the page and let the stream die.
                        // Its trace is finished first, so the watchdog watches the decode that is
                        // actually running and not the one that was abandoned.
                        val streamTrace = page.streamTrace
                        if (streamTrace != null) {
                            finishFeatureDecode(page, streamTrace, "handed-over")
                        }
                        page.streamJob?.cancel()
                        page.streaming = false
                    }
                    resolved
                }
                DecodeOwnership.StreamOwns -> {
                    // The stream owns the page and is alive: leave it, and its trace, alone.
                    page.state = PageState.IDLE
                    resolved
                }
                DecodeOwnership.Gone -> {
                    if (pageInCache(page)) page.state = PageState.IDLE
                    resolved
                }
            }
        }
        if (ownership != DecodeOwnership.WholeFile) return

        // KMK --> One trace spans every early return, transform failure and native decode failure.
        val trace = beginFeatureDecode(page)
        try {
            enterPipelineStage(page, trace, PageStage.READ)
            val stream = try {
                page.page.stream?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Page stream unavailable for ${pageName(page)}" }
                null
            } ?: run {
                val repeat = lastFeatureDecodeOutcome(page) == "no-stream"
                val recovered = if (repeat) {
                    requerySuspectPage(page, "no-stream after a loader re-resolve")
                } else {
                    requeuePageThroughLoader(page, "loader stream was unavailable")
                }
                finishFeatureDecode(page, trace, if (recovered && repeat) "source-requery" else "no-stream")
                if (recovered) {
                    startPageLoad(page)
                } else {
                    synchronized(lock) {
                        if (pageInCache(page)) page.state = PageState.IDLE
                    }
                }
                return
            }

            stream.use { input ->
                // KMK --> The page may have been evicted while its stream was being opened.
                synchronized(lock) {
                    if (!pageInCache(page) || page.isDecoded) {
                        finishFeatureDecode(page, trace, "cancelled")
                        if (pageInCache(page)) page.state = PageState.IDLE
                        return
                    }
                }

                logcat(LogPriority.INFO) { "Decoding ${pageName(page)}" }
                val started = SystemClock.uptimeMillis()
                var done = false
                try {
                    // Original bytes stay available for translation; only the display copy transforms.
                    val sourceBytes = input.readPageBytesAtMost(memoryBudget.maxPageBytes())
                    trace.bytes = sourceBytes.size
                    enterPipelineStage(page, trace, PageStage.VALIDATE)
                    val verdict = PageBytesValidator.inspect(sourceBytes)
                    trace.format = verdict.format?.label
                    trace.dimensions = if (verdict.width != null && verdict.height != null) {
                        "${verdict.width}x${verdict.height}"
                    } else {
                        null
                    }
                    if (!verdict.isAcceptable) {
                        val detail = verdict.detail ?: "Invalid image bytes (${verdict.format})"
                        if (requerySuspectPage(page, detail)) {
                            finishFeatureDecode(page, trace, "source-requery")
                            startPageLoad(page)
                            return
                        }
                        throw IOException(detail)
                    }
                    jxlByteLimitError(sourceBytes.size, verdict.format, memoryBudget.jxlPageBytes())?.let {
                        throw IOException(it)
                    }
                    verdict.width?.let { width ->
                        verdict.height?.let { height -> reserveFeatureImageSize(page, width, height) }
                    }
                    enterPipelineStage(page, trace, PageStage.ENHANCE)
                    val displayBytes = transformFeatureBytes(page, sourceBytes)
                    trace.transformed = displayBytes !== sourceBytes
                    enterPipelineStage(page, trace, PageStage.METADATA)
                    enterPipelineStage(page, trace, PageStage.DECODE)
                    buildPage(
                        page,
                        ImageDecoder.open(ByteArrayInputStream(displayBytes)),
                        streaming = false,
                        sourceBytes = sourceBytes,
                        trace = trace,
                    ) { false }
                    done = true
                    finishFeatureDecode(page, trace, if (page.isDecoded) "decoded" else "retry-generation")
                } finally {
                    val ms = SystemClock.uptimeMillis() - started
                    logcat(LogPriority.INFO) {
                        "${if (done) "Decoded" else "Failed decoding"} ${pageName(page)} in $ms ms"
                    }
                }
            }
        } catch (e: CancellationException) {
            finishFeatureDecode(page, trace, "cancelled")
            throw e
        } catch (e: Throwable) {
            finishFeatureDecode(page, trace, "error:${e::class.simpleName}")
            throw e
        }
        // KMK <--
    }

    private fun pageName(page: ViewerReaderPage): String {
        val p = page.page
        return p.imageUrl?.takeIf { it.isNotEmpty() }
            ?: p.url.takeIf { it.isNotEmpty() }
            ?: "${p.chapter.chapter.name} page ${p.index + 1}"
    }

    /** Decodes [page] while it downloads; on failure the whole-file decode takes over. */
    // KMK --> Page-specific byte transforms need a complete source; inactive ones keep streaming.
    private suspend fun startStreamDecode(page: ViewerReaderPage, live: DownloadStream) {
        if (bypassStreamingForFeatures(page)) return
        // KMK <--
        synchronized(lock) {
            if (!pageInCache(page) || page.isDecoded || page.streamedFrom?.get() === live) return
            page.streamedFrom = WeakReference(live)
        }
        scope.launch(streamDispatcher) {
            val self = coroutineContext[Job]
            val claimed = synchronized(lock) {
                val ok = pageInCache(page) && !page.isDecoded && page.page.status == Page.State.DownloadImage
                if (ok) {
                    page.streaming = true
                    // KMK --> The stream's job and its progress, so the whole-file decode can take
                    // the page over from a stream that stopped making progress.
                    page.streamJob = self
                    page.streamProgressAt = SystemClock.uptimeMillis()
                    // KMK <--
                }
                ok
            }
            if (!claimed) return@launch
            // Paced by the download, so this is mostly how long that took.
            val started = SystemClock.uptimeMillis()
            // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
            val trace = beginFeatureDecode(page)
            enterPipelineStage(page, trace, PageStage.VALIDATE)
            // KMK <--
            synchronized(lock) { page.streamTrace = trace }
            try {
                live.reader().use { reader ->
                    // KMK --> Sniff without consuming the stream, then retain upstream's partial decode.
                    reader.await(64, STREAM_WAIT_MS)
                    // KMK --> The header arrived: that is progress the deadline can measure.
                    if (reader.available() > 0) {
                        synchronized(lock) { page.streamProgressAt = SystemClock.uptimeMillis() }
                    }
                    // KMK <--
                    val verdict = PageBytesValidator.inspect(live.peek(64 * 1024))
                    if (!verdict.isAcceptable) {
                        throw IOException(verdict.detail ?: "Invalid streaming image bytes")
                    }
                    verdict.width?.let { width ->
                        verdict.height?.let { height -> reserveFeatureImageSize(page, width, height) }
                    }
                    // KMK <--
                    // available() 0 stops the read after the header.
                    val headerOnly = object : FilterInputStream(reader) {
                        override fun available() = 0
                    }
                    logcat(LogPriority.INFO) { "Decoding while downloading ${pageName(page)}" }
                    // KMK --> The stream traces under its own stage: the watchdog has to see it,
                    // because a stream that stops making progress is recovered by handing the page
                    // to the whole-file decode - which the watchdog's ladder does.
                    enterPipelineStage(page, trace, PageStage.STREAM)
                    // KMK <--
                    val chunk = ByteArray(STREAM_CHUNK)
                    ImageDecoder.open(headerOnly, complete = false).let { dec ->
                        var fed = false
                        var fedAt = 0L
                        // Blocks for new bytes: decoding again on none only repeats work.
                        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                        buildPage(page, dec, streaming = true, trace = trace) {
                            // KMK <--
                            if (fed) return@buildPage false
                            while (reader.available() == 0 && !reader.ended) {
                                if (!synchronized(lock) { pageInCache(page) }) return@buildPage false
                                // KMK --> No bytes for the deadline: the download stalled, so the
                                // stream hands the page back to the whole-file decode, which
                                // already holds the finished file.
                                if (synchronized(lock) {
                                        streamProgressStalled(SystemClock.uptimeMillis(), page.streamProgressAt)
                                    }
                                ) {
                                    throw IOException("Streaming decode made no progress")
                                }
                                // KMK <--
                                reader.await(1, STREAM_WAIT_MS)
                            }
                            val gap = fedAt + STREAM_BATCH_MS - SystemClock.uptimeMillis()
                            if (gap > 0) reader.await(Int.MAX_VALUE, gap)
                            while (reader.available() > 0) {
                                val read = reader.read(chunk)
                                if (read <= 0) break
                                dec.pushData(chunk, 0, read)
                                // KMK --> Bytes arriving are the progress the deadline measures.
                                synchronized(lock) { page.streamProgressAt = SystemClock.uptimeMillis() }
                                // KMK <--
                            }
                            fedAt = SystemClock.uptimeMillis()
                            if (reader.ended) {
                                dec.markComplete()
                                fed = true
                            }
                            true
                        }
                    }
                }
                logcat(LogPriority.INFO) {
                    "Decoded while downloading ${pageName(page)} in ${SystemClock.uptimeMillis() - started} ms"
                }
                // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                finishFeatureDecode(page, trace, if (page.isDecoded) "decoded-stream" else "cancelled")
                // KMK <--
            } catch (e: CancellationException) {
                // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                finishFeatureDecode(page, trace, "cancelled")
                // KMK <--
                throw e
            } catch (e: Exception) {
                // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                finishFeatureDecode(page, trace, "stream-fallback")
                // KMK <--
                logcat(LogPriority.DEBUG) {
                    "Streaming decode gave up after ${SystemClock.uptimeMillis() - started} ms: ${e.message}"
                }
            } catch (e: OutOfMemoryError) {
                // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                finishFeatureDecode(page, trace, "stream-oom")
                // KMK <--
                logcat(LogPriority.WARN) { "Streaming decode ran out of memory" }
            } finally {
                // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                finishFeatureDecode(page, trace, "stream-ended")
                // KMK <--
                synchronized(lock) {
                    page.streaming = false
                    // KMK --> The stream's job goes with it, and the page goes back on the queue
                    // when nothing else owns it: the whole-file decode is the path to the image.
                    if (page.streamJob === self) page.streamJob = null
                    if (page.streamTrace === trace) page.streamTrace = null
                    page.streamProgressAt = 0L
                    // KMK <--
                    // Failed download: the error, with Retry.
                    val preview = page.preview
                    val status = page.page.status
                    if (pageInCache(page) && page.imagePage === preview && status is Page.State.Error) {
                        page.preview = null
                        page.imagePage = ErrorPage(this@WebGpuViewer, page, status.error)
                        cleanupImage(preview)
                        viewerState.invalidate()
                    }
                    if (rearmAfterStream(
                            pageCached = pageInCache(page),
                            decoded = page.isDecoded,
                            sourceReady = page.page.status == Page.State.Ready,
                            ownerIdle = page.state == PageState.IDLE,
                        )
                    ) {
                        queueForDecode(page, prioritize = currentPage?.let { pageKey(it) == pageKey(page) } ?: false)
                    }
                }
            }
        }
    }

    /**
     * Decodes [dec] into [page], then closes it - unless an animation keeps it, to decode frames
     * past the first as they come due. [feed] pushes more bytes, false once all are in.
     */
    private suspend fun buildPage(
        page: ViewerReaderPage,
        dec: ImageDecoder,
        streaming: Boolean,
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        sourceBytes: ByteArray? = null,
        trace: DecodeTrace? = null,
        // KMK <--
        feed: () -> Boolean,
    ) {
        var kept = false
        try {
            // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
            decodeInto(page, dec, streaming, sourceBytes, trace, feed) { kept = true }
            // KMK <--
        } finally {
            if (!kept) dec.close()
        }
    }

    private suspend fun decodeInto(
        page: ViewerReaderPage,
        dec: ImageDecoder,
        streaming: Boolean,
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        sourceBytes: ByteArray?,
        trace: DecodeTrace?,
        // KMK <--
        feed: () -> Boolean,
        keep: () -> Unit,
    ) {
        // The decoder hands the map over unapplied - see ImageDecoder.Gainmap - because how
        // much of it to use depends on the display, so the viewer applies it.
        fun ImageDecoder.Gainmap.toInput() = let {
            GainmapInput(
                pixels = it.pixels,
                width = it.width,
                height = it.height,
                channels = it.channels,
                gamma = it.gamma,
                minContentBoost = it.minContentBoost,
                maxContentBoost = it.maxContentBoost,
                offsetSdr = it.offsetSdr,
                offsetHdr = it.offsetHdr,
            )
        }

        if (isDualPageMode()) {
            page.taggedSpreadPosition = when (dec.getTag("PageName")) {
                "Left" -> SpreadPosition.LEFT
                "Right" -> SpreadPosition.RIGHT
                null -> null
                else -> SpreadPosition.SINGLE
            }
        }

        val backgroundColor = if (general.automaticBackground) null else readerBackgroundColor()

        // SDR only: HDR skips Image's tone mapping; a gain map may need float textures.
        var previewing = streaming && !dec.isHdr && dec.hdrKind != ImageDecoder.HdrKind.GAINMAP

        // Null once the page is unwanted.
        suspend fun nextWhole(onPartial: (suspend (ImageDecoder.Frame) -> Unit)? = null): ImageDecoder.Frame? {
            while (true) {
                if (!synchronized(lock) { pageInCache(page) }) return null
                val f = try {
                    dec.decodeNext()
                } catch (e: ImageDecoder.NeedMoreDataException) {
                    if (!feed()) throw e
                    continue
                }
                if (!f.partial) return f
                // A partial views the decoder's canvas, valid only until the next step.
                f.use { if (onPartial != null && previewing) onPartial(it) }
                feed()
            }
        }

        var preview: ImagePage.ImageSingle? = null

        // Replaces the placeholder, then updates its texture in place.
        suspend fun showPartial(f: ImageDecoder.Frame) {
            if (!previewing || !f.changed) return
            val shown = preview
            if (shown == null) {
                val single = ImagePage.ImageSingle(
                    Image(
                        f.image,
                        f.width,
                        f.height,
                        createMipMaps = false,
                        backgroundColor = backgroundColor ?: readerBackgroundColor(),
                    ),
                ).apply {
                    // The tile cache would go stale.
                    highQuality = false
                    isPlaceholder = true
                }
                val installed = synchronized(lock) {
                    val old = page.imagePage
                    (pageInCache(page) && old is ProgressPage && !old.destroyed).also { ok ->
                        if (!ok) return@also
                        page.preview = single
                        page.imagePage = single
                        cleanupImage(old)
                        // KMK --> A Compose loader is already gone; fading its replacement veils it in background.
                        if (shouldFadeDecodedReplacement(
                                oldWasOnScreen = old.isOnScreen,
                                fromPreview = false,
                                oldWasComposePlaceholder = old is ImagePage.Compose,
                            )
                        ) {
                            single.fadeIn()
                        }
                        // KMK <--
                        if (!isDualPageMode() && !applyWideZoomIfNeeded(single)) applyFitModeAnchor(single)
                        viewerState.invalidate()
                    }
                }
                if (installed) preview = single else single.cleanup()
                previewing = installed
            } else {
                // Replaced, as by an error page.
                if (synchronized(lock) { page.imagePage !== shown } || shown.destroyed) {
                    previewing = false
                    return
                }
                val rect = Rect(f.dirtyX, f.dirtyY, f.dirtyX + f.dirtyWidth, f.dirtyY + f.dirtyHeight)
                shown.image?.update(f.image, rect)
                shown.invalidate()
                // A spread's page isn't on screen itself.
                viewerState.invalidate()
            }
        }

        // Nothing to preview: the whole-file decode after the download does as well,
        // without holding the one streaming thread through it.
        if (streaming && !previewing) return
        val firstFrame = nextWhole(onPartial = { showPartial(it) }) ?: return
        var secondFrame: ImageDecoder.Frame? = null
        // A new image until a page takes it.
        var orphan: Image? = null
        // Whole frames hold native pixels until closed, on every exit.
        try {
            // Streamed, a still's end and gain map are only known once all is in.
            if (streaming) {
                while (feed()) {
                    if (!synchronized(lock) { pageInCache(page) }) return
                }
                if (dec.hasNext) {
                    secondFrame = try {
                        nextWhole() ?: return
                    } catch (e: ImageDecoder.DecodeException) {
                        logcat(LogPriority.DEBUG) { "Treating as a still: ${e.message}" }
                        null
                    }
                }
            }
            val animated = if (streaming) secondFrame != null else dec.hasNext

            // KMK --> The decoder has already applied EXIF orientation. Only the independent
            // rotate-to-fit feature and the live memory cap prepare pixels before GPU ownership.
            var preparedPixels = firstFrame.image
            var preparedWidth = firstFrame.width
            var preparedHeight = firstFrame.height
            if (!animated) {
                enterPipelineStage(page, trace, PageStage.PREPARE)
                if (readerPreferences.dualPageRotateToFit().get() && preparedWidth > preparedHeight) {
                    val clockwise = !readerPreferences.dualPageRotateToFitInvert().get()
                    preparedPixels = ImageUtil.rotateQuarter(
                        preparedPixels,
                        preparedWidth,
                        preparedHeight,
                        bytesPerPixel = if (dec.isHdr) 8 else 4,
                        clockwise = clockwise,
                    )
                    val oldWidth = preparedWidth
                    preparedWidth = preparedHeight
                    preparedHeight = oldWidth
                }
                val target = downsampleTargetForDisplay(
                    preparedWidth,
                    preparedHeight,
                    memoryBudget.maxDecodedPixels(),
                    memoryBudget.displayWidthPx,
                )
                if (target != null) {
                    val (dstWidth, dstHeight) = target
                    trace?.downsampled = true
                    traceStage(trace, "downsample", "${preparedWidth}x$preparedHeight -> ${dstWidth}x$dstHeight")
                    try {
                        preparedPixels = if (dec.isHdr) {
                            ImageUtil.resizeF16(preparedPixels, preparedWidth, preparedHeight, dstWidth, dstHeight)
                        } else {
                            ImageUtil.resize(preparedPixels, preparedWidth, preparedHeight, dstWidth, dstHeight)
                        }
                        preparedWidth = dstWidth
                        preparedHeight = dstHeight
                    } catch (e: Throwable) {
                        logcat(LogPriority.WARN, e) { "Downsample failed; uploading original resolution" }
                    }
                }
            }
            // KMK <--

            // Image filters draw only base levels. Pages already made keep what they have.
            val mipMaps = !animated && viewerState.imageFilters.isEmpty()

            // A gain map belongs to a still; its headroom is the map's, not the decoder's.
            val gainmap = if (!animated && dec.hdrKind == ImageDecoder.HdrKind.GAINMAP) {
                dec.getGainmap()
            } else {
                null
            }
            val hdrHeadroom = gainmap?.headroomStops ?: dec.hdrHeadroom

            // Only trim when not animated and not in dual page mode
            val trimColors = if (!animated && cropBorders && !isDualPageMode()) {
                listOf(
                    floatArrayOf(1f, 1f, 1f),
                    floatArrayOf(0f, 0f, 0f),
                )
            } else {
                null
            }
            val crop = trimColors != null && !isContinuous && webgpuPaged.page.cropInsteadOfZoom

            // The preview's textures become the image, or frame 0; one since replaced or freed
            // (a settings reset) leaves a fresh image to install instead.
            val shown = preview?.takeIf { synchronized(lock) { page.imagePage === it && !it.destroyed } }
            // Only a page the reader hasn't moved re-homes for its trim, unless a crop resizes it.
            val wasHome = shown?.atHome == true
            // KMK --> Pace burst uploads and bind adoption to one device generation.
            val pace = WebGpuUploadPace.delayMs(
                System.currentTimeMillis(),
                WebGpuRenderer.adapterDescription.contains("PowerVR", ignoreCase = true),
            )
            if (pace > 0L) delay(pace)
            val generationBeforeUpload = WebGpuRenderer.deviceGeneration
            WebGpuUploadPace.noteUploadStarted(System.currentTimeMillis())
            // KMK <--
            val firstImage = shown?.image?.also {
                // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                it.update(preparedPixels)
                if (mipMaps) it.createMipMaps(preparedPixels)
                it.measure(preparedPixels, trimColors, trimThreshold = 0.15f, backgroundColor = backgroundColor)
                // KMK <--
                it.crop = crop
            } ?: Image(
                // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                preparedPixels,
                preparedWidth,
                preparedHeight,
                // KMK <--
                createMipMaps = mipMaps,
                trimColors = trimColors,
                trimThreshold = 0.15f,
                backgroundColor = backgroundColor,
                hdr = dec.isHdr,
                hdrHeadroom = hdrHeadroom,
                gainmap = gainmap?.toInput(),
            ).also {
                it.crop = crop
                orphan = it
            }
            val firstDuration = firstFrame.duration
            firstFrame.close()
            // KMK --> A rebuild during upload invalidates the whole result, not just its tile cache.
            val generationAfterUpload = WebGpuRenderer.deviceGeneration
            fun rejectUploadAfterRebuild(): Boolean {
                if (uploadIsOnCurrentDevice(
                        generationBeforeUpload,
                        generationAfterUpload,
                        WebGpuRenderer.deviceGeneration,
                    )
                ) {
                    return false
                }
                orphan?.let { ImagePage.ImageSingle(it).cleanup() }
                orphan = null
                synchronized(lock) {
                    if (pageInCache(page)) {
                        if (shown != null) {
                            page.imagePage = ProgressPage(this@WebGpuViewer, page.page.predictedImageSize)
                            page.preview = null
                            cleanupImage(shown)
                        }
                        page.state = PageState.IDLE
                        queueForDecode(page, prioritize = true)
                    }
                }
                return true
            }
            if (rejectUploadAfterRebuild()) return
            // KMK <--

            // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
            var decoded = false
            // KMK <--
            synchronized(lock) {
                // KMK --> Recheck under the adoption lock: the earlier acceptance and this block
                // are separate, and a rebuild between them must requeue rather than install a
                // retired texture that can never decode itself back into existence.
                if (rejectUploadAfterRebuild()) return
                // KMK <--
                val target = when {
                    // Evicted.
                    !pageInCache(page) -> null

                    // The preview becomes the image in place, keeping pan and zoom - unless
                    // something replaced it meanwhile.
                    shown != null -> shown.takeIf { page.imagePage === it && !it.destroyed }?.also {
                        page.preview = null
                        it.isPlaceholder = false
                        // Tiles for a still; an animation swaps images every frame.
                        it.highQuality = !animated
                        // Else a crop's new size would keep the old size's home and limits.
                        if ((wasHome || crop) && firstImage.trim != null && !isDualPageMode()) rehome(it)
                        // Bumps frameVersion, so a transition's cached render of the preview is stale.
                        it.invalidate()
                    }

                    // A new page in the placeholder's place.
                    !page.isDecoded && !page.imagePage.destroyed -> {
                        val imagePage = ImagePage.ImageSingle(firstImage)
                        orphan = null
                        val old = page.imagePage
                        // A failed stream's preview is already showing.
                        val fromPreview = old === page.preview
                        page.imagePage = imagePage
                        page.preview = null
                        cleanupImage(old)
                        // KMK --> Compose loader replacement is immediate; other predecessors keep upstream's fade.
                        if (shouldFadeDecodedReplacement(
                                oldWasOnScreen = old.isOnScreen,
                                fromPreview = fromPreview,
                                oldWasComposePlaceholder = old is ImagePage.Compose,
                            )
                        ) {
                            imagePage.fadeIn()
                        }
                        // KMK <--
                        if (!isDualPageMode() && !applyWideZoomIfNeeded(imagePage)) {
                            applyFitModeAnchor(imagePage)
                        }
                        imagePage
                    }

                    else -> null
                }
                if (pageInCache(page)) page.state = PageState.IDLE
                target?.also { installedPage ->
                    if (animated) {
                        // The page takes the decoder, which loops, and the second frame decoded
                        // to tell it's animated, which goes first: the rest decode as they're due.
                        keep()
                        var ahead = secondFrame
                        secondFrame = null
                        val name = pageName(page)
                        val release = {
                            ahead?.close()
                            ahead = null
                            dec.close()
                        }
                        installedPage.animate(firstDuration, release) {
                            withContext(animationDispatcher) {
                                val f = ahead?.also { ahead = null } ?: if (dec.hasNext) {
                                    val started = SystemClock.uptimeMillis()
                                    dec.decodeNext().also {
                                        logcat(LogPriority.DEBUG) {
                                            "Decoded frame ${it.index} of $name in " +
                                                "${SystemClock.uptimeMillis() - started} ms"
                                        }
                                    }
                                } else {
                                    null
                                }
                                f?.let { AnimationFrame(it.image, it.duration) { it.close() } }
                            }
                        }
                    }
                    noteIfLone(page)
                    viewerState.invalidate()
                    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                    decoded = true
                    // KMK <--
                }
            }
            // KMK --> Post-adoption compartment; translation sees original bytes, not transforms.
            if (decoded) {
                val originalBytes = sourceBytes ?: page.sourceBytes()
                page.spreadBytes = if (
                    readerPreferences.dualPageMatchHeights().get() &&
                    originalBytes.size in 1..32 * 1024 * 1024 &&
                    memoryBudget.canAffordWorkingSet(originalBytes.size.toLong())
                ) {
                    originalBytes
                } else {
                    null
                }
                publishLoadStage(page, PageStage.ADOPT)
                runPageDecodedExtensions(page, originalBytes)
            }
            // KMK <--
        } finally {
            firstFrame.close()
            secondFrame?.close()
            // Nothing took it, normally or not. A preview's image belongs to its page either way.
            orphan?.let { ImagePage.ImageSingle(it).cleanup() }
        }
    }

    /** Animates [page] to where a fresh install would place it, e.g. once its trim is known. */
    private fun rehome(page: ImagePage.ImageSingle) {
        val fromX = page.x
        val fromY = page.y
        val fromScale = page.scale
        // Cached from the old size.
        page.homeScale = -1f
        page.homeX = 0f
        page.homeY = 0f
        page.minScale = 0f
        // The placement a fresh install gets, read back and undone so it can animate there.
        page.x = page.homeX
        page.y = page.homeY
        page.scale = page.homeScale
        if (!applyWideZoomIfNeeded(page)) applyFitModeAnchor(page)
        val toX = page.x
        val toY = page.y
        val toScale = page.scale
        page.x = fromX
        page.y = fromY
        page.scale = fromScale
        page.animateTo(targetX = toX, targetY = toY, targetScale = toScale)
    }

    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    internal fun applyWideZoomIfNeeded(page: ImagePage.ImageSingle): Boolean {
        // KMK <--
        if (!paged.page.landscapeZoom) return false

        val screenW = viewerState.width
        val screenH = viewerState.viewportHeight
        if (screenW <= 0 || screenH <= 0) return false

        val image = page.image ?: return false
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        val homeScale = resolveWideZoomScale(
            page.trimWidth,
            page.trimHeight,
            image.width,
            image.height,
            screenW,
            screenH.toInt(),
        ) ?: return false
        // KMK <--

        page.parent = viewerState
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        page.homeScale = homeScale
        // KMK <--

        page.scale = page.homeScale

        val minX = page.minX(page.homeScale)
        val maxX = page.maxX(page.homeScale)

        page.x = when (imageZoomType) {
            ZoomStartPosition.LEFT -> maxX
            ZoomStartPosition.RIGHT -> minX
            ZoomStartPosition.CENTER -> 0f
        }

        page.y = page.homeY
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        applyDoubleTapZoomPolicy(page)
        // KMK <--

        return true
    }

    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    internal fun applyFitModeAnchor(page: ImagePage.ImageSingle) {
        val scaleType = paged.page.imageScaleType.value
        val image = page.image ?: return
        // KMK <--
        val screenW = viewerState.width
        val screenH = viewerState.viewportHeight
        if (screenW <= 0 || screenH <= 0) return

        val w = page.trimWidth.toFloat()
        val h = page.trimHeight.toFloat()
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        val cutoutTopPx = viewerState.cutoutTopPx
        val contentW = screenW.toFloat()
        val contentH = if (viewerState.avoidCutout && cutoutTopPx > 0f) screenH - cutoutTopPx else screenH
        val homeScale = resolveFitModeScale(scaleType, contentW, contentH, w, h) ?: return
        page.parent = viewerState
        page.homeScale = homeScale

        if (scaleType == FIT_SCALE_ORIGINAL) {
            val minScaleComputed = resolveOriginalSizeMinScale(contentW, contentH, page.width, page.height)
            if (page.homeScale < minScaleComputed) page.minScale = page.homeScale
        }

        if (scaleType == FIT_SCALE_HEIGHT || scaleType == FIT_SCALE_ORIGINAL) {
            page.homeX = when (imageZoomType) {
                ZoomStartPosition.LEFT -> page.maxX(page.homeScale)
                ZoomStartPosition.RIGHT -> page.minX(page.homeScale)
                ZoomStartPosition.CENTER -> 0f
                // KMK <--
            }
        }

        // KMK --> Preserve the cutout push-down from the paged reader, in page coordinates.
        val trimTop = image.trim?.top ?: 0
        val imageTopY = (screenH - page.height * page.homeScale) / 2f
        val trimTopY = imageTopY + trimTop * page.homeScale
        if ((scaleType == FIT_SCALE_WIDTH || scaleType == FIT_SCALE_ORIGINAL) && h * page.homeScale > screenH) {
            val target = if (viewerState.avoidCutout && cutoutTopPx > 0f) {
                if (viewerState.alwaysAvoidCutout) cutoutTopPx / 2f else cutoutTopPx
            } else {
                0f
            }
            page.homeY = resolveCutoutHomeY(target, trimTopY, page.homeScale, screenH)
        }
        // KMK <--
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        page.scale = page.homeScale
        page.x = page.homeX
        // KMK <--
        page.y = page.homeY
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        applyDoubleTapZoomPolicy(page)
        // KMK <--
    }

    protected fun preloadPage(page: ViewerPage, prioritize: Boolean = false) {
        synchronized(lock) {
            val cachedPage = findInCache(pageKey(page)) ?: return
            if (cachedPage is ViewerReaderPage) {
                // KMK --> Decoded render fetches need no demand tracking or retry lookups.
                if (!renderDemandWorkNeeded(cachedPage.isDecoded)) return
                // KMK --> Render demand tracks genuine absence and cannot immediately undo GIVE_UP.
                if (prioritize) noteFeatureDemand(cachedPage)
                if (featureDecodeRetryAllowed(cachedPage)) queueForDecode(cachedPage, prioritize)
                // KMK <--
            }
        }
    }

    /**
     * Drops decodes outside [window], and every download not yet started so that [preloadPages]
     * asks again in order. A download already running finishes; its page decodes if it's back
     * in the window by then.
     */
    private fun resetQueues(window: Set<PageKey>) {
        synchronized(lock) {
            // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
            val stale = decodeQueue.removeIf { pageKey(it) !in window }
            // KMK <--
            stale.forEach { if (it.state == PageState.QUEUED) it.state = PageState.IDLE }

            // All of them: what stays wanted is asked again, in this window's order.
            val iterator = loadJobs.entries.iterator()
            while (iterator.hasNext()) {
                val (key, job) = iterator.next()
                job.cancel()
                iterator.remove()
                if (key in window) continue
                // Never started: its watcher goes too. One downloading keeps it, to decode when done.
                (pageCache[key] as? ViewerReaderPage)?.let {
                    if (it.state == PageState.LOADING && it.page.status == Page.State.Queue) {
                        watchJobs.remove(key)?.cancel()
                        it.state = PageState.IDLE
                    }
                }
            }
        }
    }

    /**
     * Starts [page]'s download now, rather than when the one decode worker reaches it - which a
     * slow decode ahead of it holds up, and which left pages past the loader's own preload
     * waiting. Ready then queues the decode.
     */
    private fun startDownload(page: ViewerPage) {
        synchronized(lock) {
            val cachedPage = findInCache(pageKey(page)) as? ViewerReaderPage ?: return
            // KMK --> A preload must not bypass a terminal ladder before fresh demand re-arms it.
            if (!featureDecodeRetryAllowed(cachedPage)) return
            // KMK <--
            if (cachedPage.page.status == Page.State.Ready || cachedPage.isDecoded) return
            when (cachedPage.state) {
                // Watched already: only re-request, in this order.
                PageState.LOADING -> {
                    if (cachedPage.page.status == Page.State.Queue) requestDownload(cachedPage)
                    return
                }

                PageState.DECODING -> return
                // Ready requeues it, once downloaded.
                PageState.QUEUED -> decodeQueue.remove(cachedPage)
                PageState.IDLE -> {}
            }
            cachedPage.state = PageState.IDLE
            startPageLoad(cachedPage)
        }
    }

    protected fun preloadPages(page: ViewerPage) {
        // page may be a stale copy - resolve the live cache entry.
        val key = pageKey(page)
        val cachedPage = synchronized(lock) { findInCache(key) } ?: return

        // prev, then next, then current+partner - the last prioritized call ends up highest.
        val prevPages = mutableListOf<ViewerPage>()
        var p: ViewerPage? = cachedPage
        for (i in 0 until preloadBehind) {
            p = p?.prev ?: break
            prevPages.add(p)
        }
        prevPages.asReversed().forEach { preloadPage(it) }

        val nextPages = mutableListOf<ViewerPage>()
        p = cachedPage
        for (i in 0 until preloadAhead) {
            p = p?.next ?: break
            nextPages.add(p)
        }
        resetQueues((prevPages + cachedPage + nextPages).mapTo(HashSet()) { pageKey(it) })

        // Downloads in reading order, as the loader serves requests of equal priority.
        startDownload(cachedPage)
        nextPages.forEach { startDownload(it) }
        prevPages.forEach { startDownload(it) }

        nextPages.asReversed().forEach { preloadPage(it) }

        cachedPage.next?.let { preloadPage(it, prioritize = true) }
        preloadPage(cachedPage, prioritize = true)
    }

    /**
     * Tells this viewer to set the given [chapters] as active. If the pager is currently idle,
     * it sets the chapters immediately, otherwise they are saved and set when it becomes idle.
     */
    override fun setChapters(chapters: ViewerChapters) {
        // Empty too: lastIndex would be -1, and the requested page is read from it.
        val pages = chapters.currChapter.pages
        if (pages.isNullOrEmpty()) return

        // KMK --> Keep live shells when an adjacent chapter becomes ready; no mid-session splits.
        // Large images no longer rewrite the page list mid-session, so there is no split event to
        // reconcile by destroying every visible shell.
        // KMK <--
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        val freshOpen = currentPage == null
        // KMK <--
        this.viewerChapters = chapters

        // Only when nothing shows yet - re-setting chapters must not move the page.
        val page = currentPage ?: getPage(pages[min(chapters.currChapter.requestedPage, pages.lastIndex)])
        val anchor = getSpreadAnchor(page)
        currentPage = anchor
        progressPage(anchor)?.let { activity.onPageSelected(it.page) }
        preloadPages(anchor)

        viewerState.apply {
            onPageChange = onPageChange@{ delta ->
                // The viewer already showed the page at fetchPage(delta).
                // We need to update currentPage to match that.
                val current = currentPage ?: return@onPageChange

                // Navigate the same way fetchPage does
                var page = current
                val step = if (delta > 0) 1 else -1
                repeat(abs(delta)) {
                    page = nextPage(page, step) ?: return@onPageChange
                }

                // Synchronous, since the viewer walks getPage() from here - stale, and the next
                // scroll step crosses the same boundary again.
                currentPage = page
                // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
                noteFeatureScrollDirection(delta)
                saveFeaturePosition()
                // KMK <--

                // The rest ran here too, on the animation thread under the viewer's scroll lock.
                // Posted in order, so nothing is skipped or reordered - and on this viewer's own
                // MainScope, not the state's: that one dispatches inside the frame callback.
                val settled = page
                this@WebGpuViewer.scope.launch {
                    if (!isContinuous) {
                        if (!activity.isScrollingThroughPages) {
                            activity.hideMenu()
                        }
                        progressPage(settled)?.let { activity.onPageSelected(it.page) }
                    }
                    preloadPages(settled)

                    if (!isContinuous) {
                        (settled as? ViewerTransitionPage)?.let { transitionPage ->
                            if (transitionPage.prevChapter == null || transitionPage.nextChapter == null) {
                                activity.showMenu()
                            }
                        }
                    }
                }
            }

            invalidate()
        }
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        onFeatureChaptersSet(chapters, freshOpen)
        // KMK <--
    }

    /**
     * Tells this viewer to move to the given [page].
     * In dual page mode, aligns to the start of the spread containing the page.
     */
    override fun moveToPage(page: ReaderPage) {
        // Pin first: resolving a target outside the cached window trims the cache.
        pinnedFromPage = currentPage?.let { buildSpreadPage(it) }
        moveToPage(getSpreadAnchor(getPage(page)))
    }

    private fun moveToPage(newPage: ViewerPage) {
        // KMK --> Preserve the outgoing position even when a jump follows a recent page crossing.
        saveFeaturePosition(force = true)
        invalidateFeatureRestore()
        // KMK <--
        val previousPage = currentPage
        // Before preloadPages below trims the cache - see [pinnedFromPage].
        val fromSpread = previousPage?.let { buildSpreadPage(it) }
        pinnedFromPage = fromSpread
        synchronized(lock) { flushDeferredCleanup() }

        currentPage = newPage
        progressPage(newPage)?.let { activity.onPageSelected(it.page) }
        preloadPages(newPage)

        (newPage as? ViewerTransitionPage)?.let { ViewerTransitionPage ->
            if (ViewerTransitionPage.prevChapter == null || ViewerTransitionPage.nextChapter == null) {
                activity.showMenu()
            }
        }

        if (previousPage == null) return

        val direction = when (previousPage) {
            is ViewerReaderPage if newPage is ViewerReaderPage -> if (previousPage.page.chapter ==
                newPage.page.chapter
            ) {
                (newPage.page.index - previousPage.page.index).coerceIn(-1, 1)
            } else if (previousPage.page.chapter == newPage.prevChapter) {
                1
            } else {
                -1
            }

            is ViewerTransitionPage if newPage is ViewerReaderPage -> if (previousPage.nextChapter ==
                newPage.page.chapter
            ) {
                1
            } else {
                -1
            }

            is ViewerReaderPage if newPage is ViewerTransitionPage -> if (previousPage.page.chapter ==
                newPage.prevChapter
            ) {
                1
            } else {
                -1
            }

            else -> 0
        }

        if (direction != 0 && fromSpread != null) {
            animateTurn(direction, fromSpread)
        } else {
            viewerState.invalidate()
        }
    }

    /** How a [moveToPage] turn is shown. [direction] is 1 forward through the pages, -1 back. */
    protected open fun animateTurn(direction: Int, fromSpread: ImagePage) {
        viewerState.transitionFromPage = fromSpread
        viewerState.animatePageTurn(if (isReversed) direction else -direction)
    }

    override fun moveForward() = if (isReversed) moveLeft() else moveRight()

    override fun moveBackward() = if (isReversed) moveRight() else moveLeft()

    protected open fun moveRight() {
        viewerState.getPage(0)?.let { page ->
            if (paged.navigateToPan) {
                val minX = page.minX(page.scale)
                val maxX = page.maxX(page.scale)
                // Where a running pan is headed, else where it sits.
                val currentX = page.animationTargetX ?: page.x

                val c = if (isVertical && imageZoomType == ZoomStartPosition.RIGHT) -1 else 1
                val x = (currentX - c / page.scale).coerceIn(minX, maxX)

                if (!currentX.closeTo(x)) {
                    page.animateTo(targetX = x, targetY = page.y)
                    return
                }
            }

            navigateSpread(if (isReversed) -1 else 1)
        }
    }

    protected open fun moveLeft() {
        viewerState.getPage(0)?.let { page ->
            if (paged.navigateToPan) {
                val minX = page.minX(page.scale)
                val maxX = page.maxX(page.scale)
                val currentX = page.animationTargetX ?: page.x

                val c = if (isVertical && imageZoomType == ZoomStartPosition.RIGHT) -1 else 1
                val x = (currentX + c / page.scale).coerceIn(minX, maxX)

                if (!currentX.closeTo(x)) {
                    page.animateTo(targetX = x, targetY = page.y)
                    return
                }
            }

            navigateSpread(if (isReversed) 1 else -1)
        }
    }

    /** Target anchor page one spread past [from], in [direction] (positive = forward). */
    private fun nextPage(from: ViewerPage, direction: Int): ViewerPage? {
        var page = getSpreadAnchor(from)

        page = if (direction > 0) {
            if (page is ViewerReaderPage && spreadPartner(page) != null) {
                page.next?.next ?: return null
            } else {
                page.next ?: return null
            }
        } else {
            page.prev ?: return null
        }

        return getSpreadAnchor(page)
    }

    private fun navigateSpread(direction: Int) {
        val target = currentPage?.let { nextPage(it, direction) } ?: return
        moveToPage(target)
    }
}
