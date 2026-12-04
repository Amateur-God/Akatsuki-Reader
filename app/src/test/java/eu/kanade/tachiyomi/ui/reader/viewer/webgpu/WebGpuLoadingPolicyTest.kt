package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import kotlin.math.abs

@Execution(ExecutionMode.CONCURRENT)
class WebGpuLoadingPolicyTest {
    @Test
    fun `initial viewport-sized placeholder keeps natural loading geometry`() {
        val layout = continuousLoadingLayout(1_080f, 1_920f, 1_080f, 1_920f)

        layout.firstViewportHeight shouldBe 1_920f
        layout.contentScale shouldBe 1f
    }

    @Test
    fun `predicted long strip puts loading centre inside first viewport`() {
        val footprint = predictedLoadingFootprint(800, 20_000)!!
        val pageWidth = footprint.width.toFloat()
        val pageHeight = footprint.height.toFloat()
        val viewportWidth = 1_080f
        val viewportHeight = 1_920f
        val hostScale = viewportWidth / pageWidth
        val oldCentre = pageHeight * hostScale * 0.625f

        val layout = continuousLoadingLayout(pageWidth, pageHeight, viewportWidth, viewportHeight)
        val visibleCentre = layout.firstViewportHeight * hostScale * 0.625f

        (oldCentre > viewportHeight) shouldBe true
        (abs(visibleCentre - viewportHeight * 0.625f) < 0.001f) shouldBe true
        (abs(layout.contentScale * hostScale - 1f) < 0.0001f) shouldBe true
    }

    @Test
    fun `ordinary and wide pages keep their loading UI visible and unscaled`() {
        listOf(
            predictedLoadingFootprint(800, 1_200)!!,
            predictedLoadingFootprint(1_600, 800)!!,
        ).forEach { footprint ->
            val hostScale = 1_080f / footprint.width
            val layout = continuousLoadingLayout(
                footprint.width.toFloat(),
                footprint.height.toFloat(),
                1_080f,
                1_920f,
            )
            val visiblePageHeight = footprint.height * hostScale
            val expectedCentre = minOf(visiblePageHeight, 1_920f) * 0.625f

            (abs(layout.firstViewportHeight * hostScale * 0.625f - expectedCentre) < 0.001f) shouldBe true
            (abs(layout.contentScale * hostScale - 1f) < 0.0001f) shouldBe true
        }
    }

    @Test
    fun `unsized geometry has a finite safe fallback`() {
        val unsized = continuousLoadingLayout(0f, 0f, 1_080f, 1_920f)
        unsized.firstViewportHeight shouldBe 0f
        unsized.contentScale shouldBe 1f

        val noViewport = continuousLoadingLayout(82f, 2_048f, 0f, 0f)
        noViewport.firstViewportHeight shouldBe 2_048f
        noViewport.contentScale shouldBe 1f

        val invalid = continuousLoadingLayout(Float.NaN, Float.NaN, 1_080f, 1_920f)
        invalid.firstViewportHeight shouldBe 0f
        invalid.contentScale shouldBe 1f

        val infinite = continuousLoadingLayout(Float.POSITIVE_INFINITY, 2_048f, 1_080f, 1_920f)
        infinite.firstViewportHeight shouldBe 2_048f
        infinite.contentScale shouldBe 1f
    }

    @Test
    fun `side padding uses the real content-column width`() {
        continuousLoadingViewportWidth(360f, 1_080, 1_080) shouldBe 360f
        continuousLoadingViewportWidth(360f, 1_080, 540) shouldBe 180f
        continuousLoadingViewportWidth(360f, 1_080, 0) shouldBe 360f
        continuousLoadingViewportWidth(360f, 0, 540) shouldBe 360f
        continuousLoadingViewportWidth(360f, 1_080, 2_160) shouldBe 360f
        continuousLoadingViewportWidth(Float.NaN, 1_080, 540) shouldBe 0f

        val footprint = predictedLoadingFootprint(800, 20_000)!!
        val hostScale = 540f / footprint.width
        val layout = continuousLoadingLayout(
            footprint.width.toFloat(),
            footprint.height.toFloat(),
            540f,
            1_920f,
        )
        (abs(layout.firstViewportHeight * hostScale * 0.625f - 1_200f) < 0.001f) shouldBe true
        (abs(layout.contentScale * hostScale - 1f) < 0.0001f) shouldBe true
    }

    @Test
    fun `prediction still reserves aspect-correct page geometry`() {
        val footprint = predictedLoadingFootprint(800, 20_000)!!
        footprint.width.shouldBe(82)
        footprint.height.shouldBe(2_048)
        predictedLoadingFootprint(0, 100).shouldBe(null)
    }
}
