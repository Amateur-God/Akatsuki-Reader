#!/usr/bin/env python3
"""Extract the real WebGPU tap/navigation path into a small JVM fixture.

The Android/renderer types are replaced by fakes, but every navigation decision and page-edge
getter below is copied from the current production WebGpuViewer.kt. A fix or regression in that
file therefore changes what this harness executes.
"""

from pathlib import Path
import sys


def block(source: str, marker: str, start: int = 0) -> str:
    declaration = source.index(marker, start)
    opening = source.index("{", declaration)
    depth = 0
    for index in range(opening, len(source)):
        char = source[index]
        if char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                return source[declaration:index + 1]
    raise ValueError(f"Unclosed block for {marker}")


def line(source: str, marker: str) -> str:
    start = source.index(marker)
    return source[start:source.index("\n", start)]


def main() -> None:
    if len(sys.argv) != 3:
        raise SystemExit("usage: prepare_webgpu_tap_path.py WebGpuViewer.kt OUTPUT.kt")

    viewer = Path(sys.argv[1]).read_text()
    output = Path(sys.argv[2])

    on_tap_start = viewer.index("onTap = { offset ->")
    on_tap_end = viewer.index("onLongTap =", on_tap_start)
    on_tap = viewer[on_tap_start:on_tap_end]
    tap_when = block(on_tap, "when (navigation.")

    reader_start = viewer.index("inner class ViewerReaderPage")
    transition_start = viewer.index("inner class ViewerTransitionPage")

    snippets = {
        "TAP_WHEN": tap_when,
        "TRANSITION_PREV": block(viewer, "override val prev: ViewerPage?", transition_start),
        "TRANSITION_NEXT": block(viewer, "override val next: ViewerPage?", transition_start),
        "READER_PREV_CHAPTER": block(viewer, "override val prevChapter: ReaderChapter?", reader_start),
        "READER_NEXT_CHAPTER": block(viewer, "override val nextChapter: ReaderChapter?", reader_start),
        "READER_PREV": block(viewer, "override val prev: ViewerPage?", reader_start),
        "READER_NEXT": block(viewer, "override val next: ViewerPage?", reader_start),
        "MOVE_TO_NEXT": block(viewer, "override fun moveToNext()"),
        "MOVE_TO_PREVIOUS": block(viewer, "fun moveToPrevious()"),
        "MOVE_FORWARD": line(viewer, "override fun moveForward()"),
        "MOVE_BACKWARD": line(viewer, "override fun moveBackward()"),
        "MOVE_RIGHT": block(viewer, "protected open fun moveRight()"),
        "MOVE_LEFT": block(viewer, "protected open fun moveLeft()"),
        "NEXT_PAGE": block(viewer, "private fun nextPage(from: ViewerPage, direction: Int)"),
        "NAVIGATE_SPREAD": block(viewer, "private fun navigateSpread(direction: Int)"),
    }

    template = r'''package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import android.graphics.PointF
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation.NavigationRegion
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigationAction

interface WebGpuTapContract {
    fun moveToNext()
    fun moveForward()
    fun moveBackward()
}

enum class ZoomStartPosition { LEFT, RIGHT, CENTER }

class ReaderChapter(
    val id: Long?,
    var pages: List<ReaderPage>? = null,
    val state: State = State.Loaded,
) {
    sealed class State {
        data object Loaded : State()
    }
}

class ReaderPage(val chapter: ReaderChapter, val index: Int)

data class ViewerChapters(
    val currChapter: ReaderChapter,
    val prevChapter: ReaderChapter? = null,
    val nextChapter: ReaderChapter? = null,
)

class TapActivity(private val events: MutableList<String>) {
    fun toggleMenu() {
        events += "menu"
    }
}

class TapRenderPage {
    val scale = 1f
    val x = 0f
    val y = 0f
    val animationTargetX: Float? = null
    fun minX(scale: Float) = 0f
    fun maxX(scale: Float) = 0f
    fun animateTo(targetX: Float, targetY: Float) = Unit
}

class TapViewerState {
    private val page = TapRenderPage()
    fun getPage(index: Int): TapRenderPage = page
}

class TapPagedSettings(val navigateToPan: Boolean = false)
class TapGeneralSettings(var alwaysShowChapterTransition: Boolean)

fun Float.closeTo(other: Float): Boolean = kotlin.math.abs(this - other) < 0.0001f

class WebGpuTapPath(
    val isReversed: Boolean,
    var viewerChapters: ViewerChapters?,
    alwaysShowChapterTransition: Boolean,
    val events: MutableList<String> = mutableListOf(),
) : WebGpuTapContract {
    val activity = TapActivity(events)
    val viewerState = TapViewerState()
    val paged = TapPagedSettings()
    val general = TapGeneralSettings(alwaysShowChapterTransition)
    val isVertical = false
    val imageZoomType = ZoomStartPosition.LEFT
    var currentPage: ViewerPage? = null

    private val readerPages = mutableMapOf<Pair<Long?, Int>, ViewerReaderPage>()
    private val transitionPages = mutableMapOf<Pair<Long?, Long?>, ViewerTransitionPage>()

    abstract inner class ViewerPage {
        abstract val label: String
        abstract val prevChapter: ReaderChapter?
        abstract val nextChapter: ReaderChapter?
        abstract val prev: ViewerPage?
        abstract val next: ViewerPage?
    }

    inner class ViewerTransitionPage(
        override val prevChapter: ReaderChapter?,
        override val nextChapter: ReaderChapter?,
    ) : ViewerPage() {
        override val label = "transition:${prevChapter?.id}:${nextChapter?.id}"

        @TRANSITION_PREV@

        @TRANSITION_NEXT@
    }

    inner class ViewerReaderPage(val page: ReaderPage) : ViewerPage() {
        override val label = "page:${page.chapter.id}:${page.index}"

        @READER_PREV_CHAPTER@

        @READER_NEXT_CHAPTER@

        @READER_PREV@

        @READER_NEXT@
    }

    fun getPage(page: ReaderPage, referencePage: ViewerPage? = null): ViewerReaderPage =
        readerPages.getOrPut(page.chapter.id to page.index) { ViewerReaderPage(page) }

    fun getPage(
        prevChapter: ReaderChapter?,
        nextChapter: ReaderChapter?,
        referencePage: ViewerPage? = null,
    ): ViewerTransitionPage = transitionPages.getOrPut(prevChapter?.id to nextChapter?.id) {
        ViewerTransitionPage(prevChapter, nextChapter)
    }

    fun preloadChapterThenRetry(chapter: ReaderChapter) = Unit

    fun show(page: ReaderPage) {
        currentPage = getPage(page)
    }

    fun tap(navigation: ViewerNavigation, x: Float, y: Float = 0.5f) {
        val offset = PointF(x, y)
        @TAP_WHEN@
    }

    private fun moveToPage(newPage: ViewerPage) {
        currentPage = newPage
        events += newPage.label
    }

    @MOVE_TO_NEXT@

    @MOVE_TO_PREVIOUS@

    @MOVE_FORWARD@

    @MOVE_BACKWARD@

    @MOVE_RIGHT@

    @MOVE_LEFT@

    private fun getSpreadAnchor(page: ViewerPage): ViewerPage = page

    private fun spreadPartner(page: ViewerReaderPage): ViewerReaderPage? = null

    @NEXT_PAGE@

    @NAVIGATE_SPREAD@
}
'''

    for name, snippet in snippets.items():
        template = template.replace(f"@{name}@", snippet)

    leftovers = [token for token in snippets if f"@{token}@" in template]
    if leftovers:
        raise ValueError(f"Unexpanded snippets: {leftovers}")
    output.write_text(template)


if __name__ == "__main__":
    main()
