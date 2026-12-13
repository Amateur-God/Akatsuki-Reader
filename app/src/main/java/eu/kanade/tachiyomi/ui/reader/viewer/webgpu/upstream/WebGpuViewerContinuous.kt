// KMK --> Preserve reviewed hook islands around imports; keep their contents manually sorted.
@file:Suppress("ktlint:standard:import-ordering")
// KMK <--

package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

// KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
import androidx.compose.foundation.layout.Box
// KMK <--
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import ca.mpreg.webgpuviewer.viewer.ImagePage
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuous
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.mouseWheelPaging
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlin.math.max

class WebGpuViewerContinuous(activity: ReaderActivity, val useGap: Boolean = false) :
    WebGpuViewer(activity, isReversed = false, isVertical = true, viewerState = ImageViewerContinuousState()) {

    override val isContinuous: Boolean get() = true

    // How many pages the viewport shows depends on the zoom, and a page on screen has to be
    // decoded rather than merely reserved - so the window follows what the last frame reached.
    // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
    override val preloadAhead get() = continuousPreloadAhead()
    override val preloadBehind get() = continuousPreloadBehind()
    // KMK <--

    override val cacheSize get() = 2 + 2 * max(4, state.pagesAbove + state.pagesBelow)

    private val state get() = viewerState as ImageViewerContinuousState

    // KMK --> Chapter identity comes from stable ids, with object identity as the pre-database fallback.
    private val chapterProgress = WebGpuContinuousProgress<ReaderPage> { first, second ->
        val firstId = first.chapter.chapter.id
        val secondId = second.chapter.chapter.id
        if (firstId != null && secondId != null) firstId == secondId else first.chapter === second.chapter
    }
    // KMK <--

    @Composable
    override fun Content(modifier: Modifier) {
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        Box(modifier = modifier) {
            ImageViewerContinuous(modifier = Modifier.mouseWheelPaging(this@WebGpuViewerContinuous), state = state)
            HyoukanPerfHud()
        }
        // KMK <--
    }

    init {
        // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
        applyContinuousFeatureSettings()
        // KMK <--
        state.backgroundColor = readerBackgroundColor()
        // KMK --> Entry style follows its setting live.
        state.entryAnimation = pageEntryAnimationOf(readerPreferences.pageEntryAnimation().get())
        readerPreferences.pageEntryAnimation().changes()
            .onEach { state.entryAnimation = pageEntryAnimationOf(it) }
            .launchIn(scope)
        state.entryDurationScale = pageEntryDurationScaleOf(readerPreferences.pageEntryDuration().get())
        readerPreferences.pageEntryDuration().changes()
            .onEach { state.entryDurationScale = pageEntryDurationScaleOf(it) }
            .launchIn(scope)
        // KMK <--

        state.onViewport = { readThrough ->
            val pageChanged = readThrough !== lastReadThrough
            // KMK --> Report chapter boundaries even when read-through has not changed.
            reportContinuousProgress(readThrough, pageChanged)
            // KMK <--
            if (pageChanged) {
                lastReadThrough = readThrough
                readThrough?.let { select(it) }
            }

            val page0 = state.getPage(0)
            val edge = (page0 is TransitionPage && page0.prevChapter == null) ||
                (readThrough is TransitionPage && readThrough.nextChapter == null)

            val first = wasAtEdge == null
            val edgeChanged = edge != wasAtEdge
            wasAtEdge = edge
            if (edge) {
                if (edgeChanged) scope.launch { activity.showMenu() }
            } else if (!first && (edgeChanged || pageChanged) && !activity.isScrollingThroughPages) {
                scope.launch { activity.hideMenu() }
            }
        }
    }

    /** Null until the first frame, so opening mid-document neither shows nor hides. */
    @Volatile
    private var wasAtEdge: Boolean? = null

    @Volatile
    private var lastReadThrough: ImagePage? = null

    // KMK --> Chapter changes use the anchor immediately; page changes retain read-through semantics.
    private fun reportContinuousProgress(readThrough: ImagePage?, readThroughChanged: Boolean) {
        chapterProgress.update(
            currentPage = (currentPage as? ViewerReaderPage)?.page,
            readThroughPage = if (readThroughChanged) readerPageFor(readThrough) else null,
            readThroughChanged = readThroughChanged,
        ) { page ->
            scope.launch { activity.onPageSelected(page) }
        }
    }
    // KMK <--

    /**
     * Mark [imagePage] read - its bottom has cleared the viewport, which is later than
     * onPageChange's "top arrived" and the reason this mode selects from here: scrolling up to
     * reveal the page above would otherwise walk progress back past pages still on screen.
     */
    private fun select(imagePage: ImagePage) {
        val page = readerPageFor(imagePage) ?: return
        // KMK --> Save read-through here; report progress through the chapter-aware path above.
        saveFeaturePosition(readerPage = page)
        // KMK <--
    }

    // KMK --> Resume saves resolve the same read-through page, including a null/off-window anchor.
    internal fun readerPageFor(imagePage: ImagePage?): ReaderPage? {
        // Off the page itself: a transition page is never currentPage (the scroll walk stops
        // before it), so it is the first thing a preload evicts.
        if (imagePage is TransitionPage) return imagePage.prevChapter?.pages?.lastOrNull()
        if (imagePage == null) return null

        // Only an image page needs the lookup - nothing on it names its ReaderPage. Evicted
        // means scrolled well clear of, so there is no progress left to report.
        return (viewerPageFor(imagePage) as? ViewerReaderPage)?.page
    }
    // KMK <--

    override fun destroy() {
        state.onViewport = null
        lastReadThrough = null
        wasAtEdge = null
        super.destroy()
    }

    private fun scrollByHalfPage(direction: Int) {
        state.animateScroll(direction * state.height / 2f)
    }

    override fun moveRight() = scrollByHalfPage(1)

    override fun moveLeft() = scrollByHalfPage(-1)

    override fun moveToPage(page: ReaderPage) {
        super.moveToPage(page)
        wasAtEdge = null
        lastReadThrough = null
        // KMK --> The base move already reported this target; reject the previous chapter's viewport.
        chapterProgress.reset(page)
        // KMK <--
        // Also for a jump to the page already showing, which turns nothing to slide in.
        state.resetScroll()
    }

    override fun animateTurn(direction: Int, fromSpread: ImagePage) {
        state.animateSlideIn(direction)
    }
}
