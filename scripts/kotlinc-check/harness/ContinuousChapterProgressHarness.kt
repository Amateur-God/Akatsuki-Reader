import ca.mpreg.webgpuviewer.viewer.ImagePage
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.TransitionPage
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuViewerContinuous
import java.io.File

private var failures = 0

private fun check(label: String, condition: Boolean) {
    if (condition) {
        println("ok: $label")
    } else {
        failures++
        println("FAIL: $label")
    }
}

private fun expectProgress(
    label: String,
    activity: ReaderActivity,
    chapterId: Long,
    pageIndex: Int,
    totalPages: Int,
) {
    val expected = ReaderActivity.Progress(chapterId, pageIndex, totalPages)
    check("$label (expected $expected, actual ${activity.progress})", activity.progress == expected)
}

private class Fixture {
    val previous = ReaderChapter(id = 1, pageCount = 3)
    val next = ReaderChapter(id = 2, pageCount = 5)
    val activity = ReaderActivity()
    val viewer = WebGpuViewerContinuous(activity)
    val images: Map<ReaderPage, ImagePage> =
        (previous.pages.orEmpty() + next.pages.orEmpty()).associateWith(viewer::register)

    fun show(page: ReaderPage) = viewer.show(images.getValue(page))

    fun viewport(readThrough: ImagePage?) {
        (viewer.viewerState as ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState)
            .onViewport?.invoke(readThrough)
    }

    fun image(page: ReaderPage): ImagePage = images.getValue(page)

    fun page(chapter: ReaderChapter, index: Int): ReaderPage = chapter.pages!!.get(index)
}

private fun forwardTransition() {
    val fixture = Fixture()
    val oldLast = fixture.page(fixture.previous, 2)
    val newFirst = fixture.page(fixture.next, 0)
    val newSecond = fixture.page(fixture.next, 1)

    fixture.show(oldLast)
    fixture.viewport(fixture.image(oldLast))
    expectProgress("initial previous-chapter progress", fixture.activity, 1, 2, 3)

    fixture.show(newFirst)
    fixture.viewport(fixture.image(oldLast))
    expectProgress("forward boundary resets even when read-through is unchanged", fixture.activity, 2, 0, 5)

    fixture.viewport(TransitionPage(fixture.previous, fixture.next))
    expectProgress("stale transition cannot restore the previous chapter", fixture.activity, 2, 0, 5)

    fixture.viewport(fixture.image(newFirst))
    expectProgress("new chapter read-through keeps its own page total", fixture.activity, 2, 0, 5)

    fixture.show(newSecond)
    fixture.viewport(fixture.image(newFirst))
    expectProgress("unchanged read-through preserves read-through semantics", fixture.activity, 2, 0, 5)
    fixture.viewport(fixture.image(newSecond))
    expectProgress("new chapter read-through advances its page index", fixture.activity, 2, 1, 5)
}

private fun backwardTransition() {
    val fixture = Fixture()
    val oldLast = fixture.page(fixture.previous, 2)
    val oldMiddle = fixture.page(fixture.previous, 1)
    val newFirst = fixture.page(fixture.next, 0)

    fixture.show(newFirst)
    fixture.viewport(fixture.image(newFirst))
    expectProgress("initial next-chapter progress", fixture.activity, 2, 0, 5)

    fixture.show(oldLast)
    fixture.viewport(fixture.image(newFirst))
    expectProgress("backward boundary selects the previous chapter and its last page", fixture.activity, 1, 2, 3)

    fixture.viewport(fixture.image(oldLast))
    expectProgress("previous chapter read-through keeps its own page total", fixture.activity, 1, 2, 3)

    fixture.show(oldMiddle)
    fixture.viewport(fixture.image(oldLast))
    expectProgress("backward reveal does not walk past the read-through page", fixture.activity, 1, 2, 3)
    fixture.viewport(fixture.image(oldMiddle))
    expectProgress("backward read-through updates within the previous chapter", fixture.activity, 1, 1, 3)
}

private fun explicitJumpThenStaleViewport() {
    val fixture = Fixture()
    val oldLast = fixture.page(fixture.previous, 2)
    val jumpTarget = fixture.page(fixture.next, 3)

    fixture.show(oldLast)
    fixture.viewport(fixture.image(oldLast))
    fixture.viewer.moveToPage(jumpTarget)
    expectProgress("explicit jump reports its target", fixture.activity, 2, 3, 5)

    fixture.viewport(fixture.image(oldLast))
    expectProgress("stale viewport cannot undo an explicit chapter jump", fixture.activity, 2, 3, 5)
}

private fun verticalNavigatorIntegration() {
    val activity = File("app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderActivity.kt").readText()
    val viewModel = File("app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderViewModel.kt").readText()
    val navigator = File("app/src/main/java/eu/kanade/presentation/reader/components/ChapterNavigator.kt").readText()
    val vertical = navigator.substringAfter("fun ChapterNavigatorVert(").substringBefore("@Preview")

    check("ReaderActivity supplies its current page to the bars", "currentPage = state.currentPage" in activity)
    check("ReaderActivity supplies its current chapter total to the bars", "totalPages = state.totalPages" in activity)
    check("ReaderViewModel activates the selected page's chapter", "loadNewChapter(selectedChapter)" in viewModel)
    check("ReaderViewModel total comes from the active chapter", "currentChapter?.pages?.size" in viewModel)
    check("vertical progress uses the selected page value", "value = currentPage" in vertical)
    check("vertical progress uses the active chapter page range", "valueRange = 1..totalPages" in vertical)
}

fun main() {
    forwardTransition()
    backwardTransition()
    explicitJumpThenStaleViewport()
    verticalNavigatorIntegration()

    if (failures > 0) throw AssertionError("$failures chapter-progress assertion(s) failed")
    println("ok: all forward, backward, jump and vertical-progress assertions passed")
}
