// Runs the REAL NovelPageLayout swipe policy. Paged EPUBs deliberately make their CSS scroll
// container gesture-inert, so an ordinary horizontal fling must become one page turn; without this
// policy the WebView accepts the gesture and moves nothing.

import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelPageLayout

private var failures = 0

private fun check(label: String, cond: Boolean) {
    if (cond) {
        println("ok: $label")
    } else {
        failures++
        println("FAIL: $label")
    }
}

private fun turn(
    dx: Float = -160f,
    dy: Float = 4f,
    vx: Float = -1_200f,
    vy: Float = 30f,
    forwardIsLeft: Boolean = false,
    inverted: Boolean = false,
): Boolean? = NovelPageLayout.swipeTurn(
    distanceX = dx,
    distanceY = dy,
    velocityX = vx,
    velocityY = vy,
    minimumDistance = 24f,
    minimumVelocity = 400f,
    forwardIsLeft = forwardIsLeft,
    inverted = inverted,
)

fun main() {
    check("left swipe advances a left-to-right book", turn() == true)
    check("right swipe goes back in a left-to-right book", turn(dx = 160f, vx = 1_200f) == false)
    check("left swipe goes back when forward pages lie left", turn(forwardIsLeft = true) == false)
    check(
        "right swipe advances when forward pages lie left",
        turn(dx = 160f, vx = 1_200f, forwardIsLeft = true) == true,
    )
    check("navigation inversion flips the turn", turn(inverted = true) == false)

    check("vertical fling is not a page turn", turn(dx = 4f, dy = -160f, vx = 30f, vy = -1_200f) == null)
    check("diagonal fling is not a page turn", turn(dx = -150f, dy = -140f, vx = -1_200f, vy = -1_100f) == null)
    check("slow drag is not a fling", turn(vx = -100f) == null)
    check("short movement is not a swipe", turn(dx = -8f) == null)
    check("stationary gesture is not a swipe", turn(dx = 0f, vx = 0f) == null)
    check("non-finite input is rejected", turn(dx = Float.NaN) == null)
    check("non-finite velocity is rejected", turn(vx = Float.POSITIVE_INFINITY) == null)

    check("distance threshold is inclusive", turn(dx = -24f) == true)
    check("velocity threshold is inclusive", turn(vx = -400f) == true)

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        throw AssertionError("$failures NovelSwipeHarness cases failed")
    }
}
