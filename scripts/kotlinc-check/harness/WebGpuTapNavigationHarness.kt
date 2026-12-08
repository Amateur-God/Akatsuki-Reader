import android.graphics.PointF
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences.TappingInvertMode
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation
import eu.kanade.tachiyomi.ui.reader.viewer.navigation.LNavigation
import eu.kanade.tachiyomi.ui.reader.viewer.navigation.RightAndLeftNavigation
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuTapPath

private var failures = 0

private fun check(label: String, condition: Boolean) {
    if (condition) {
        println("ok: $label")
    } else {
        failures++
        println("FAIL: $label")
    }
}

private enum class Side { LEFT, RIGHT }

private fun chapter(id: Long, pageCount: Int): ReaderChapter =
    ReaderChapter(id).also { chapter ->
        chapter.pages = List(pageCount) { index -> ReaderPage(chapter, index) }
    }

private class Fixture(
    reversed: Boolean,
    inversion: TappingInvertMode,
    transitions: Boolean = false,
) {
    val previous = chapter(1, 3)
    val current = chapter(2, 3)
    val next = chapter(3, 3)
    val viewer = WebGpuTapPath(
        isReversed = reversed,
        viewerChapters = ViewerChapters(current, previous, next),
        alwaysShowChapterTransition = transitions,
    )
    val navigation = RightAndLeftNavigation(inversion, reversed)

    fun show(chapter: ReaderChapter, index: Int) {
        viewer.show(chapter.pages!!.get(index))
    }

    fun tap(side: Side) {
        viewer.tap(navigation, if (side == Side.LEFT) 0.1f else 0.9f)
    }
}

private fun rawSideMovesForward(side: Side, reversed: Boolean, inversion: TappingInvertMode): Boolean {
    val readingForward = if (reversed) side == Side.LEFT else side == Side.RIGHT
    return if (inversion.shouldInvertHorizontal) !readingForward else readingForward
}

private fun sideForMovement(forward: Boolean, reversed: Boolean, inversion: TappingInvertMode): Side {
    val effectiveForward = if (inversion.shouldInvertHorizontal) !forward else forward
    return if (effectiveForward == reversed) Side.LEFT else Side.RIGHT
}

private fun rawZoneMatrix() {
    for (reversed in listOf(false, true)) {
        for (inversion in TappingInvertMode.entries) {
            for (side in Side.entries) {
                val fixture = Fixture(reversed, inversion)
                fixture.show(fixture.current, 1)
                val expectedIndex = if (rawSideMovesForward(side, reversed, inversion)) 2 else 0
                fixture.tap(side)
                check(
                    "raw $side ${if (reversed) "RTL" else "LTR"} $inversion reaches page $expectedIndex",
                    fixture.viewer.currentPage?.label == "page:2:$expectedIndex",
                )
            }
        }
    }
}

private fun namedZoneMatrix() {
    for (reversed in listOf(false, true)) {
        for (inversion in TappingInvertMode.entries) {
            for (y in listOf(0.05f, 0.95f)) {
                val fixture = Fixture(reversed, inversion)
                val navigation = LNavigation(inversion, reversed)
                val region = navigation.getAction(PointF(0.5f, y))
                val forward = when (region) {
                    ViewerNavigation.NavigationRegion.NEXT -> true
                    ViewerNavigation.NavigationRegion.PREV -> false
                    else -> error("Expected a named L-navigation zone, got $region")
                }
                fixture.show(fixture.current, 1)
                fixture.viewer.tap(navigation, 0.5f, y)
                val expectedIndex = if (forward) 2 else 0
                check(
                    "named $region ${if (reversed) "RTL" else "LTR"} $inversion remains ${if (forward) "forward" else "backward"}",
                    fixture.viewer.currentPage?.label == "page:2:$expectedIndex",
                )
            }
        }
    }
}

private fun chapterBoundaries() {
    for (reversed in listOf(false, true)) {
        for (inversion in TappingInvertMode.entries) {
            for (forward in listOf(false, true)) {
                val fixture = Fixture(reversed, inversion)
                val side = sideForMovement(forward, reversed, inversion)
                val expected = if (forward) "page:3:0" else "page:1:2"
                fixture.show(fixture.current, if (forward) 2 else 0)
                fixture.tap(side)
                check(
                    "direct ${if (forward) "forward" else "backward"} chapter boundary ${if (reversed) "RTL" else "LTR"} $inversion reaches $expected",
                    fixture.viewer.currentPage?.label == expected,
                )
            }
        }
    }
}

private fun transitionBoundaries() {
    for (reversed in listOf(false, true)) {
        for (inversion in listOf(TappingInvertMode.NONE, TappingInvertMode.HORIZONTAL)) {
            for (forward in listOf(false, true)) {
                val fixture = Fixture(reversed, inversion, transitions = true)
                val side = sideForMovement(forward, reversed, inversion)
                val transition = if (forward) "transition:2:3" else "transition:1:2"
                val destination = if (forward) "page:3:0" else "page:1:2"
                fixture.show(fixture.current, if (forward) 2 else 0)
                fixture.tap(side)
                val stoppedAtTransition = fixture.viewer.currentPage?.label == transition
                fixture.tap(side)
                check(
                    "transition ${if (forward) "forward" else "backward"} ${if (reversed) "RTL" else "LTR"} $inversion uses edge then $destination",
                    stoppedAtTransition && fixture.viewer.currentPage?.label == destination,
                )
            }
        }
    }
}

private fun menuDoesNotMove() {
    val fixture = Fixture(reversed = true, inversion = TappingInvertMode.BOTH)
    fixture.show(fixture.current, 1)
    fixture.viewer.tap(fixture.navigation, 0.5f)
    check(
        "center menu tap neither turns nor double-inverts",
        fixture.viewer.currentPage?.label == "page:2:1" && fixture.viewer.events == listOf("menu"),
    )
}

fun main() {
    rawZoneMatrix()
    namedZoneMatrix()
    chapterBoundaries()
    transitionBoundaries()
    menuDoesNotMove()

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
