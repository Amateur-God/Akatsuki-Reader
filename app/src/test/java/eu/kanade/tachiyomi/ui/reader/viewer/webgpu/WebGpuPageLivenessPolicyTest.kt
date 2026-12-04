package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuPageLivenessPolicyTest {
    @Test
    fun `loader deadline is bounded and clock safe`() {
        val started = 100_000L
        stuckLoadRecoveryDue(started + STUCK_LOAD_DEADLINE_MS - 1, started) shouldBe false
        stuckLoadRecoveryDue(started + STUCK_LOAD_DEADLINE_MS, started) shouldBe true
        stuckLoadRecoveryDue(100_000L, 0L) shouldBe false
        stuckLoadRecoveryDue(started - 1, started) shouldBe false
    }

    @Test
    fun `give up remains terminal until demand was genuinely absent`() {
        stuckRetryAllowed(STUCK_REDRIVE_HARD_LIMIT) shouldBe true
        stuckRetryAllowed(STUCK_REDRIVE_HARD_LIMIT + 1) shouldBe false

        val now = 200_000L
        stuckRetryDemandReset(now, now - 1_000L, now - 1_000L) shouldBe false
        stuckRetryDemandReset(now, now - STUCK_REDRIVE_FRESH_WINDOW_MS, now - STUCK_REDRIVE_FRESH_WINDOW_MS) shouldBe false
        stuckRetryDemandReset(now, now - 6_000L, now - 6_000L) shouldBe true
        stuckRetryDemandReset(now, now - 6_000L, now - 1_000L) shouldBe false
    }
}
