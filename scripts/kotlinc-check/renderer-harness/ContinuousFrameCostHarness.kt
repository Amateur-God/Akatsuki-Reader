import android.content.res.Resources
import android.util.DisplayMetrics
import android.util.Log
import androidx.webgpu.GPUDevice
import ca.mpreg.webgpuviewer.renderer.WebGpuRenderer
import ca.mpreg.webgpuviewer.viewer.ImagePage
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll

private const val VIEWPORT_WIDTH = 1080
private const val VIEWPORT_HEIGHT = 2400
private const val SHORT_PAGE_HEIGHT = 100
private const val UNCHANGED_BUDGET = 26
private const val MOVING_BUDGET = 53

private fun mockAndroidLogging() {
    mockkStatic(Log::class)
    every { Log.i(any<String>(), any<String>()) } returns 0
    every { Log.w(any<String>(), any<String>()) } returns 0
    every { Log.w(any<String>(), any<String>(), any<Throwable>()) } returns 0
    every { Log.e(any<String>(), any<String>()) } returns 0
    every { Log.e(any<String>(), any<String>(), any<Throwable>()) } returns 0
}

private fun mockDisplayResources() {
    val metrics = mockk<DisplayMetrics>(relaxed = true).also {
        it.densityDpi = 160
        it.density = 1f
    }
    val resources = mockk<Resources>(relaxed = true)
    every { resources.displayMetrics } returns metrics
    mockkStatic(Resources::class)
    every { Resources.getSystem() } returns resources
}

private class CountingPage(
    width: Int,
    height: Int,
    private val onHeightRead: () -> Unit,
) : ImagePage.Render(width, height) {
    var measuredHeight: Int = height

    override val height: Int
        get() {
            onHeightRead()
            return measuredHeight
        }
}

/** Real viewer state; only the page provider and platform/GPU boundaries are replaced. */
private class FrameFixture(
    pageHeights: List<Int>,
    initialPage: Int = 0,
) {
    var fetchCalls = 0
    var heightReads = 0
    var anchor = initialPage

    val state = ImageViewerContinuousState().also {
        it.renderer.width = VIEWPORT_WIDTH
        it.renderer.height = VIEWPORT_HEIGHT
    }

    val pages = pageHeights.map { height ->
        CountingPage(VIEWPORT_WIDTH, height) { heightReads++ }
    }

    init {
        check(anchor in pages.indices)
        state.fetchPage = { offset ->
            fetchCalls++
            pages.getOrNull(anchor + offset)
        }
        state.onPageChange = { delta -> anchor += delta }
    }

    private val captureMethod = ImageViewerContinuousState::class.java
        .getDeclaredMethod("captureRenderState")
        .apply { isAccessible = true }

    fun capture() {
        captureMethod.invoke(state)
    }

    fun resetCounts() {
        fetchCalls = 0
        heightReads = 0
    }
}

private fun shortPageFixture() = FrameFixture(List(30) { SHORT_PAGE_HEIGHT })

private fun measureSteadyState(): Pair<Int, Int> {
    val fixture = shortPageFixture()
    fixture.capture()

    fixture.resetCounts()
    fixture.capture()
    val unchangedFetches = fixture.fetchCalls
    val unchangedHeightReads = fixture.heightReads

    fixture.resetCounts()
    fixture.state.scrollBy(1f)
    fixture.capture()
    val movingFetches = fixture.fetchCalls
    val movingHeightReads = fixture.heightReads

    println(
        "measured: unchanged fetch=$unchangedFetches height=$unchangedHeightReads; " +
            "scrollBy(1)+capture fetch=$movingFetches height=$movingHeightReads",
    )
    return unchangedFetches to movingFetches
}

private fun checkZeroHeightBoundary() {
    val fixture = FrameFixture(listOf(1_000, 0, 0, 0, 0, 0))
    fixture.capture()
    fixture.state.scrollBy(50_000f)
    fixture.capture()
    check(fixture.anchor == 1) { "Zero-height boundary landed on ${fixture.anchor}, not page 1" }
    check(fixture.state.scrollY == 0f) { "Zero-height boundary retained ${fixture.state.scrollY}px" }
    check(fixture.state.documentY == 1_000f) {
        "Zero-height boundary document position moved to ${fixture.state.documentY}"
    }
    println("ok: zero-height page stops a large fling at its top without carrying the remainder")
}

private fun checkDocumentEndAndBackwardClamp() {
    val fixture = FrameFixture(List(3) { 1_000 })
    fixture.state.renderer.height = 1_200
    fixture.capture()
    fixture.state.scrollBy(10_000f)
    fixture.capture()
    check(fixture.anchor == 1) { "Document-end backward clamp landed on ${fixture.anchor}, not page 1" }
    check(fixture.state.scrollY == 800f) {
        "Document-end backward clamp produced scrollY=${fixture.state.scrollY}, expected 800"
    }
    check(fixture.state.documentY == 1_800f) {
        "Document-end clamp produced documentY=${fixture.state.documentY}, expected 1800"
    }

    fixture.state.scrollBy(-10_000f)
    fixture.capture()
    check(fixture.anchor == 0 && fixture.state.scrollY == 0f && fixture.state.documentY == 0f) {
        "Backward walk did not return to the document top: " +
            "page=${fixture.anchor} scrollY=${fixture.state.scrollY} documentY=${fixture.state.documentY}"
    }
    println("ok: document-end backward clamp and return to the document top preserve their positions")
}

private fun checkResizeAndDecodeGrowth() {
    val fixture = FrameFixture(List(30) { 1_000 })
    fixture.capture()
    fixture.state.scrollBy(500f)
    fixture.capture()
    check(fixture.state.scrollY == 500f)

    fixture.state.renderer.width = 2_000
    fixture.pages[0].measuredHeight = 2_000
    fixture.capture()
    check(fixture.state.scrollY == 1_000f) {
        "Viewport resize did not preserve fractional progress: ${fixture.state.scrollY}"
    }

    fixture.pages[0].measuredHeight = 4_000
    fixture.capture()
    check(fixture.state.scrollY == 1_000f) {
        "Decode growth did not preserve absolute progress: ${fixture.state.scrollY}"
    }
    println("ok: viewport resize preserves fractional progress and decode growth preserves absolute progress")
}

fun main() {
    val status = try {
        mockAndroidLogging()
        mockDisplayResources()
        WebGpuRenderer.requestTileCache(false)
        WebGpuRenderer.device = GPUDevice::class.java.getDeclaredConstructor().newInstance()
        WebGpuRenderer.initError = IllegalStateException("Offline continuous frame-cost harness")

        val (unchangedFetches, movingFetches) = measureSteadyState()
        checkZeroHeightBoundary()
        checkDocumentEndAndBackwardClamp()
        checkResizeAndDecodeGrowth()

        check(
            unchangedFetches <= UNCHANGED_BUDGET &&
                movingFetches <= MOVING_BUDGET
        ) {
            "LEGACY-RED steady-state provider budget: " +
                "unchanged=$unchangedFetches (target <=$UNCHANGED_BUDGET), " +
                "scrollBy(1)+capture=$movingFetches (target <=$MOVING_BUDGET)"
        }
        println(
            "ok: steady-state provider budget unchanged=$unchangedFetches " +
                "(<=$UNCHANGED_BUDGET), moving=$movingFetches (<=$MOVING_BUDGET)",
        )
        0
    } catch (error: Throwable) {
        error.printStackTrace()
        1
    } finally {
        unmockkAll()
    }
    // The renderer's executor is deliberately process-long and non-daemon on Android.
    kotlin.system.exitProcess(status)
}
