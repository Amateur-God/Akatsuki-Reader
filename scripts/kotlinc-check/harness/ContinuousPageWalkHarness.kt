import ca.mpreg.webgpuviewer.viewer.ContinuousForwardPageAction
import ca.mpreg.webgpuviewer.viewer.continuousForwardPageAction

private var failures = 0

private fun check(label: String, condition: Boolean) {
    if (condition) {
        println("ok: $label")
    } else {
        failures++
        println("FAIL: $label")
    }
}

private data class StripPage(val name: String, val contentHeight: Float, val gap: Float = 0f) {
    val slotHeight: Float get() = contentHeight + gap
}

fun main() {
    check(
        "a measured page holds before its bottom",
        continuousForwardPageAction(900.0, 1_000f, 1_000f) == ContinuousForwardPageAction.HOLD_POSITION,
    )
    check(
        "the exact page boundary holds",
        continuousForwardPageAction(1_000.0, 1_000f, 1_000f) == ContinuousForwardPageAction.HOLD_POSITION,
    )
    check(
        "a measured page advances past its bottom",
        continuousForwardPageAction(1_001.0, 1_000f, 1_000f) == ContinuousForwardPageAction.ADVANCE_PAGE,
    )
    check(
        "a measured page's trailing gap remains scrollable",
        continuousForwardPageAction(1_100.0, 1_000f, 1_200f) == ContinuousForwardPageAction.HOLD_POSITION,
    )
    check(
        "a measured page advances after its trailing gap",
        continuousForwardPageAction(1_201.0, 1_000f, 1_200f) == ContinuousForwardPageAction.ADVANCE_PAGE,
    )
    check(
        "an unsized page waits instead of advancing",
        continuousForwardPageAction(500.0, 0f, 0f) == ContinuousForwardPageAction.WAIT_FOR_SIZE,
    )
    check(
        "a page gap cannot make an unsized page walkable",
        continuousForwardPageAction(500.0, 0f, 200f) == ContinuousForwardPageAction.WAIT_FOR_SIZE,
    )
    check(
        "a negative content height is not walkable",
        continuousForwardPageAction(500.0, -1f, 0f) == ContinuousForwardPageAction.WAIT_FOR_SIZE,
    )
    check(
        "NaN content height is not walkable",
        continuousForwardPageAction(500.0, Float.NaN, 0f) == ContinuousForwardPageAction.WAIT_FOR_SIZE,
    )
    check(
        "infinite content height is not walkable",
        continuousForwardPageAction(500.0, Float.POSITIVE_INFINITY, 0f) == ContinuousForwardPageAction.WAIT_FOR_SIZE,
    )

    val pages = listOf(
        StripPage("chapter 1 / current", 1_000f),
        StripPage("chapter 1 / loading", 0f),
        StripPage("chapter 2 / loading", 0f),
        StripPage("chapter 2 / next loading", 0f),
        StripPage("chapter 3 / loading", 0f),
        StripPage("chapter 3 -> 4 boundary", 0f),
    )
    var index = 0
    var scrollY = 50_000.0
    var guard = 0
    while (guard++ < 100) {
        val page = pages[index]
        when (continuousForwardPageAction(scrollY, page.contentHeight, page.slotHeight)) {
            ContinuousForwardPageAction.HOLD_POSITION -> break
            ContinuousForwardPageAction.WAIT_FOR_SIZE -> {
                scrollY = 0.0
                break
            }
            ContinuousForwardPageAction.ADVANCE_PAGE -> {
                if (index == pages.lastIndex) {
                    scrollY = page.slotHeight.toDouble()
                    break
                }
                scrollY -= page.slotHeight
                index++
            }
        }
    }
    check("a fling stops at chapter 1's first loading page", pages[index].name == "chapter 1 / loading")
    check("an unsized landing discards unconsumed fling distance", scrollY == 0.0)
    check("the repro cannot reach the chapter 3 -> 4 boundary", index < pages.lastIndex)

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
