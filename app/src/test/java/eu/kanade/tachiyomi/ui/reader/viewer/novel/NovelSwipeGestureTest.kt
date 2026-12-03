package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NovelSwipeGestureTest {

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

    @Test
    fun `horizontal flings follow the book direction`() {
        turn() shouldBe true
        turn(dx = 160f, vx = 1_200f) shouldBe false
        turn(forwardIsLeft = true) shouldBe false
        turn(dx = 160f, vx = 1_200f, forwardIsLeft = true) shouldBe true
    }

    @Test
    fun `navigation inversion reverses the page turn`() {
        turn(inverted = true) shouldBe false
        turn(dx = 160f, vx = 1_200f, inverted = true) shouldBe true
    }

    @Test
    fun `vertical diagonal slow and short gestures do not turn pages`() {
        turn(dx = 4f, dy = -160f, vx = 30f, vy = -1_200f) shouldBe null
        turn(dx = -150f, dy = -140f, vx = -1_200f, vy = -1_100f) shouldBe null
        turn(vx = -100f) shouldBe null
        turn(dx = -8f) shouldBe null
        turn(dx = 0f, vx = 0f) shouldBe null
    }

    @Test
    fun `thresholds are inclusive and invalid inputs are ignored`() {
        turn(dx = -24f) shouldBe true
        turn(vx = -400f) shouldBe true
        turn(dx = Float.NaN) shouldBe null
        turn(vx = Float.POSITIVE_INFINITY) shouldBe null
    }
}
