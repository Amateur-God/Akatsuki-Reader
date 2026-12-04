package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuResidencyPolicyTest {
    @Test
    fun `visible and in-flight pages cannot become eviction victims`() {
        canEvictViewerPage(false, false, false, false, true, false) shouldBe false
        canEvictViewerPage(false, false, false, false, false, true) shouldBe false
        canEvictViewerPage(false, false, false, false, true, true) shouldBe false
    }

    @Test
    fun `existing protected pages remain protected`() {
        listOf(
            booleanArrayOf(true, false, false, false),
            booleanArrayOf(false, true, false, false),
            booleanArrayOf(false, false, true, false),
            booleanArrayOf(false, false, false, true),
        ).forEach { (reference, keep, current, pinned) ->
            canEvictViewerPage(reference, keep, current, pinned, false, false) shouldBe false
        }
        canEvictViewerPage(false, false, false, false, false, false) shouldBe true
    }

    @Test
    fun `uncaptured compose placeholders do not create phantom memory pressure`() {
        estimatedResidentImageBytes(720, 4_096, false) shouldBe 0L
        estimatedResidentImageBytes(720, 4_096, true) shouldBe 15_728_640L
        estimatedResidentImageBytes(100, 200, true) shouldBe 106_666L
        estimatedResidentImageBytes(0, 200, true) shouldBe 0L
    }
}
