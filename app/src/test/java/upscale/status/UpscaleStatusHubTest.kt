package upscale.status

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class UpscaleStatusHubTest {

    @Test
    fun `progress needs a declared total`() {
        val hub = UpscaleStatusHub()
        hub.markRunning(1L, 2L, 0, "backend")
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe null
    }

    @Test
    fun `progress counts settled pages against the total`() {
        val hub = UpscaleStatusHub()
        hub.markTotal(1L, 2L, total = 4)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 0

        hub.markDone(1L, 2L, 0, "backend", null, 0, fromCache = false)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 25

        hub.markSkipped(1L, 2L, 1, "too small")
        hub.markFailed(1L, 2L, 2, "backend", "boom")
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 75

        // A page still running is not settled.
        hub.markRunning(1L, 2L, 3, "backend")
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 75

        hub.markDone(1L, 2L, 3, "backend", null, 0, fromCache = false)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 100
    }

    @Test
    fun `a zero total hides the ring again`() {
        val hub = UpscaleStatusHub()
        hub.markTotal(1L, 2L, total = 2)
        hub.markDone(1L, 2L, 0, "backend", null, 0, fromCache = false)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 50

        hub.markTotal(1L, 2L, total = 0)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe null
        // Pages stay for the HUD.
        hub.chapterStatus(1L, 2L)?.upscaledCount shouldBe 1
    }

    @Test
    fun `progress is per chapter and never exceeds the total`() {
        val hub = UpscaleStatusHub()
        hub.markTotal(1L, 2L, total = 2)
        hub.markTotal(1L, 3L, total = 10)
        // More settled pages than declared (e.g. a reader also upscaled them).
        hub.markDone(1L, 2L, 0, "backend", null, 0, fromCache = false)
        hub.markDone(1L, 2L, 1, "backend", null, 0, fromCache = false)
        hub.markDone(1L, 2L, 2, "backend", null, 0, fromCache = false)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 100
        hub.chapterStatus(1L, 3L)?.progressPercent shouldBe 0
    }
}
