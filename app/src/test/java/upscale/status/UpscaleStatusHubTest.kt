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
    fun `progress counts the producer's processed pages against the total`() {
        val hub = UpscaleStatusHub()
        hub.markTotal(1L, 2L, total = 4)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 0

        hub.markProgress(1L, 2L, 1)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 25

        // Page marks do not move the ring: the HUD page map is capped, so only the
        // producer's own count can span a long chapter.
        hub.markDone(1L, 2L, 0, "backend", null, 0, fromCache = false)
        hub.markSkipped(1L, 2L, 1, "too small")
        hub.markFailed(1L, 2L, 2, "backend", "boom")
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 25

        hub.markProgress(1L, 2L, 3)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 75

        hub.markProgress(1L, 2L, 4)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 100

        // An over-reported count still cannot exceed the ring.
        hub.markProgress(1L, 2L, 9)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 100
    }

    @Test
    fun `a zero total hides the ring again`() {
        val hub = UpscaleStatusHub()
        hub.markTotal(1L, 2L, total = 2)
        hub.markProgress(1L, 2L, 1)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 50

        hub.markTotal(1L, 2L, total = 0)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe null
        // Pages stay for the HUD.
        hub.markDone(1L, 2L, 0, "backend", null, 0, fromCache = false)
        hub.chapterStatus(1L, 2L)?.upscaledCount shouldBe 1
    }

    @Test
    fun `progress is per chapter and a new run resets it`() {
        val hub = UpscaleStatusHub()
        hub.markTotal(1L, 2L, total = 2)
        hub.markTotal(1L, 3L, total = 10)
        hub.markProgress(1L, 2L, 2)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 100
        hub.chapterStatus(1L, 3L)?.progressPercent shouldBe 0

        hub.markTotal(1L, 2L, total = 4)
        hub.chapterStatus(1L, 2L)?.progressPercent shouldBe 0
    }
}
