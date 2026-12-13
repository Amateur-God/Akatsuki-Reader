package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import ca.mpreg.webgpuviewer.viewer.PageEntryAnimation
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuPageEntrySettingTest {

    @Test
    fun `every stored style maps to its renderer style`() {
        pageEntryAnimationOf("NONE") shouldBe PageEntryAnimation.NONE
        pageEntryAnimationOf("CONNECTED_TILE") shouldBe PageEntryAnimation.CONNECTED_TILE
        pageEntryAnimationOf("FADE_IN") shouldBe PageEntryAnimation.FADE_IN
        pageEntryAnimationOf("GROW_IN") shouldBe PageEntryAnimation.GROW_IN
        pageEntryAnimationOf("SLIDE_SIDE") shouldBe PageEntryAnimation.SLIDE_SIDE
        pageEntryAnimationOf("TILES") shouldBe PageEntryAnimation.TILES
        pageEntryAnimationOf("JIGSAW") shouldBe PageEntryAnimation.JIGSAW
        pageEntryAnimationOf("ASSEMBLER") shouldBe PageEntryAnimation.ASSEMBLER
        pageEntryAnimationOf("MASONRY") shouldBe PageEntryAnimation.MASONRY
    }

    @Test
    fun `unknown or missing values keep the default`() {
        pageEntryAnimationOf(null) shouldBe PageEntryAnimation.CONNECTED_TILE
        pageEntryAnimationOf("") shouldBe PageEntryAnimation.CONNECTED_TILE
        pageEntryAnimationOf("SOMETHING_ELSE") shouldBe PageEntryAnimation.CONNECTED_TILE
    }

    @Test
    fun `duration percent maps to a bounded scale`() {
        pageEntryDurationScaleOf(100) shouldBe 1f
        pageEntryDurationScaleOf(25) shouldBe 0.25f
        pageEntryDurationScaleOf(400) shouldBe 4f
        // Missing, legacy or out-of-range values clamp instead of stalling or hiding the page.
        pageEntryDurationScaleOf(null) shouldBe 1f
        pageEntryDurationScaleOf(0) shouldBe 0.25f
        pageEntryDurationScaleOf(500) shouldBe 4f
    }
}
