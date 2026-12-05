package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuContinuousZoomPolicyTest {
    @Test
    fun `the existing preference releases the home-scale clamp`() {
        resolveContinuousZoomLock(zoomOutDisabled = true) shouldBe false
    }

    @Test
    fun `the default retains the home-scale clamp`() {
        resolveContinuousZoomLock(zoomOutDisabled = false) shouldBe true
    }
}
