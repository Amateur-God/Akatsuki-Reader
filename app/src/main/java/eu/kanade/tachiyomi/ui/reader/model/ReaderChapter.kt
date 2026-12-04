package eu.kanade.tachiyomi.ui.reader.model

import eu.kanade.domain.chapter.model.toDbChapter
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import kotlinx.coroutines.flow.MutableStateFlow
import tachiyomi.core.common.util.system.logcat
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Identity indexes over one page list, plus the list they were built from.
 *
 * The list reference is what makes it safe: [ReaderChapter.positionOf] only trusts the indices when
 * they came from the exact list instance it just read, so a reader racing [ReaderChapter.replacePages]
 * either sees the previous pair (and rebuilds) or the new one - never new indices against an old list.
 *
 * The map is built in one pass and published beside its list, so readers never see new positions
 * against an old list.
 */
private class PositionIndex(
    val pages: List<ReaderPage>,
    val positions: IdentityHashMap<ReaderPage, Int>,
)

/** Builds the identity-to-list-position map in one pass. */
internal fun buildPageIndexes(
    pages: List<ReaderPage>,
    positions: IdentityHashMap<ReaderPage, Int>,
) {
    pages.forEachIndexed { index, page -> positions[page] = index }
}

/** Initial capacity for the identity map of a list of [size] pages. */
internal fun pageIndexCapacity(size: Int): Int = size.coerceAtLeast(1) * 2

data class ReaderChapter(val chapter: Chapter) {

    val stateFlow = MutableStateFlow<State>(State.Wait)
    var state: State
        get() = stateFlow.value
        set(value) {
            stateFlow.value = value
        }

    val pages: List<ReaderPage>?
        get() = (state as? State.Loaded)?.pages

    /**
     * Bumped every time the loaded page list is replaced wholesale.
     *
     * Identity rather than a hash of the list, so it is a cheap read on the render path and cannot
     * collide. Callers compare it against the value they last built from.
     */
    val pageListVersion: Int get() = pageListVersionCounter.get()

    /**
     * Atomic rather than a plain counter, because the writers are not guaranteed to be one thread.
     * A split runs on a loader worker while a fresh
     * [eu.kanade.tachiyomi.ui.reader.loader.ChapterLoader] load runs on its own, so two of them can
     * touch the same chapter - and a non-atomic `++` on a volatile int loses one of the two
     * increments, leaving a viewer to reconcile against a version it has already seen and never
     * notice the list it missed.
     */
    private val pageListVersionCounter = AtomicInteger()

    /**
     * Replaces the loaded page list and announces it. Every writer that changes the list's contents
     * or length must go through here, or the viewers will keep rendering the previous one.
     */
    fun replacePages(newPages: List<ReaderPage>) {
        // KMK --> Index first, state second. Publishing the list before its index left a window
        // in which every reader that arrived had to rebuild the whole IdentityHashMap itself on
        // the render thread - the exact cost building it here exists to avoid - and the reader that
        // lost the race stored its index for the *old* list, so the next one rebuilt again.
        val positions = IdentityHashMap<ReaderPage, Int>(pageIndexCapacity(newPages.size))
        buildPageIndexes(newPages, positions)
        positionIndex = PositionIndex(newPages, positions)
        state = State.Loaded(newPages)
        pageListVersionCounter.incrementAndGet()
    }

    @Volatile
    private var positionIndex: PositionIndex? = null

    /**
     * Indexes for [list], rebuilt whenever the cached pair was built from a different list - so
     * [positionOf] can never answer from two different lists.
     */
    private fun indexesFor(list: List<ReaderPage>?): PositionIndex? {
        if (list == null) return null
        val cached = positionIndex
        if (cached != null && cached.pages === list) return cached
        val positions = IdentityHashMap<ReaderPage, Int>(pageIndexCapacity(list.size))
        buildPageIndexes(list, positions)
        return PositionIndex(list, positions).also { positionIndex = it }
    }

    /**
     * Position of [page] in the current page list, or -1 when it is not in it.
     *
     * Match by identity, since two distinct pages can legitimately share an index across a chapter
     * swap, and a source's immutable index is not a safe identity token.
     *
     * Backed by an [IdentityHashMap] rather than a linear scan: the continuous viewer resolves this
     * for every page either side of the anchor on every rendered frame, so a 500-page webtoon
     * chapter was paying 500 identity comparisons per lookup, times dozens of lookups per frame.
     */
    fun positionOf(page: ReaderPage): Int = indexesFor(pages)?.positions?.get(page) ?: -1

    /** Position to persist for [page], falling back to its source index when it is not listed. */
    fun savedIndexOf(page: ReaderPage): Int = positionOf(page).takeIf { it >= 0 } ?: page.index

    /** One-based position to show for [page], falling back to its source index when unlisted. */
    fun displayNumber(page: ReaderPage): Int = savedIndexOf(page) + 1

    var pageLoader: PageLoader? = null

    var requestedPage: Int = 0

    private var references = 0

    constructor(chapter: tachiyomi.domain.chapter.model.Chapter) : this(chapter.toDbChapter())

    fun ref() {
        references++
    }

    fun unref() {
        references--
        if (references == 0) {
            if (pageLoader != null) {
                logcat { "Recycling chapter ${chapter.name}" }
            }
            pageLoader?.recycle()
            pageLoader = null
            state = State.Wait
        }
    }

    sealed interface State {
        data object Wait : State
        data object Loading : State
        data class Error(val error: Throwable) : State
        data class Loaded(val pages: List<ReaderPage>) : State
    }
}
