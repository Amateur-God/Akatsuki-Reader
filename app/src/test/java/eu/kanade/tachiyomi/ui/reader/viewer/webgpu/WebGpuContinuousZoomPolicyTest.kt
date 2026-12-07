package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuContinuousZoomPolicyTest {
    @Test
    fun `disable zoom out locks the strip to the width it is fitted at`() {
        resolveContinuousZoomLock(zoomOutDisabled = true) shouldBe true
    }

    @Test
    fun `the default lets the strip be pulled out`() {
        resolveContinuousZoomLock(zoomOutDisabled = false) shouldBe false
    }

    @Test
    fun `a locked strip settles at the width it is fitted at`() {
        resolveContinuousMinScale(zoomOutDisabled = true, homeScale = 1f) shouldBe 0f
    }

    @Test
    fun `an unlocked strip settles at the zoom-out floor`() {
        resolveContinuousMinScale(zoomOutDisabled = false, homeScale = 1f) shouldBe CONTINUOUS_ZOOM_OUT_FLOOR
    }

    @Test
    fun `the zoom-out floor never rises above the width the strip is fitted at`() {
        resolveContinuousMinScale(zoomOutDisabled = false, homeScale = 0.05f) shouldBe 0.05f
    }

    @Test
    fun `a locked strip below its width is pulled back`() {
        resolveContinuousRestingScale(zoomOutDisabled = true, homeScale = 1f, scale = 0.4f) shouldBe 1f
    }

    @Test
    fun `an unlocked strip keeps the zoom it was left at`() {
        resolveContinuousRestingScale(zoomOutDisabled = false, homeScale = 1f, scale = 0.4f) shouldBe 0.4f
    }
}
