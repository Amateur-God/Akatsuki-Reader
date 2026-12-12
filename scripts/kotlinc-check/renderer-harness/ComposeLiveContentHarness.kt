import android.content.res.Resources
import android.util.DisplayMetrics
import android.util.Log
import androidx.compose.ui.unit.IntSize
import androidx.webgpu.GPUDevice
import ca.mpreg.webgpuviewer.renderer.WebGpuRenderer
import ca.mpreg.webgpuviewer.viewer.ImagePage
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import ca.mpreg.webgpuviewer.viewer.ImageViewerState
import ca.mpreg.webgpuviewer.viewer.PagePlacement
import ca.mpreg.webgpuviewer.viewer.composeWindowPlacement
import ca.mpreg.webgpuviewer.viewer.composeCaptureDue
import ca.mpreg.webgpuviewer.viewer.liveWindowPresentationReady
import ca.mpreg.webgpuviewer.viewer.shouldCaptureComposePage
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll

private fun mockAndroid() {
    mockkStatic(Log::class)
    every { Log.i(any<String>(), any<String>()) } returns 0
    every { Log.w(any<String>(), any<String>()) } returns 0
    every { Log.w(any<String>(), any<String>(), any<Throwable>()) } returns 0
    every { Log.e(any<String>(), any<String>()) } returns 0
    every { Log.e(any<String>(), any<String>(), any<Throwable>()) } returns 0
    val metrics = mockk<DisplayMetrics>(relaxed = true).also {
        it.densityDpi = 160
        it.density = 1f
    }
    val resources = mockk<Resources>(relaxed = true)
    every { resources.displayMetrics } returns metrics
    mockkStatic(Resources::class)
    every { Resources.getSystem() } returns resources
}

fun main() {
    val status = try {
        mockAndroid()
        WebGpuRenderer.requestTileCache(false)
        WebGpuRenderer.device = GPUDevice::class.java.getDeclaredConstructor().newInstance()
        WebGpuRenderer.initError = IllegalStateException("Offline Compose policy harness")

        val captured = ImagePage.Compose()
        val live = object : ImagePage.Compose() {
            override val usesLiveWindow: Boolean get() = true
        }
        val placement = PagePlacement(12f, 34f, 1f)

        check(composeWindowPlacement(captured, placement, stillPasses = 0) == null)
        println("ok: an ordinary moving Compose page still waits for stillness")
        check(composeWindowPlacement(captured, placement, stillPasses = 3) == placement)
        println("ok: an ordinary settled Compose page uses the live window")
        check(composeWindowPlacement(live, placement, stillPasses = 0) == placement)
        println("ok: live loading chrome follows the viewport while it is moving")
        check(composeWindowPlacement(live, null, stillPasses = 20) == null)
        println("ok: an off-screen live page has no window placement")
        check(shouldCaptureComposePage(captured))
        println("ok: ordinary Compose pages retain snapshot capture")
        check(shouldCaptureComposePage(live)) {
            "a live loader with no presented window frame has no snapshot fallback"
        }
        println("ok: live loading chrome captures a fallback before its first window frame")
        check(!liveWindowPresentationReady(warmup = 1))
        check(liveWindowPresentationReady(warmup = 0))
        println("ok: warmup draws cannot discard the snapshot fallback")
        check(!shouldCaptureComposePage(live, liveWindowPresented = true))
        println("ok: a proven live window draw stops further snapshot capture")

        val interval = 50_000_000L
        check(composeCaptureDue(hasSnapshot = false, warmup = 0, sinceLastCaptureNanos = 0, intervalNanos = interval))
        println("ok: the first snapshot always captures")
        check(composeCaptureDue(hasSnapshot = true, warmup = 2, sinceLastCaptureNanos = 0, intervalNanos = interval))
        println("ok: warmup captures are never paced")
        check(!composeCaptureDue(hasSnapshot = true, warmup = 0, sinceLastCaptureNanos = 16_000_000, intervalNanos = interval))
        println("ok: a moving page's animated chrome is not re-uploaded every frame")
        check(composeCaptureDue(hasSnapshot = true, warmup = 0, sinceLastCaptureNanos = interval, intervalNanos = interval))
        println("ok: a capture lands once the interval has elapsed")

        val above = ImagePage.Dummy(100, 200)
        val current = ImagePage.Dummy(100, 200)
        val below = ImagePage.Dummy(100, 200)
        val continuous = ImageViewerContinuousState()
        continuous.renderer.width = 300
        continuous.renderer.height = 600
        var fetches = 0
        continuous.fetchPage = { index ->
            fetches++
            when (index) {
                -1 -> above
                0 -> current
                1 -> below
                else -> null
            }
        }
        ImageViewerState::class.java.getDeclaredField("onScreenPages").apply {
            isAccessible = true
            set(continuous, listOf(above, current, below))
        }
        fetches = 0
        check(continuous.screenPlacement(above) != null)
        println("ok: a live page above the anchor has a real screen placement")
        check(fetches <= 1) { "above-anchor placement walked the forward page chain $fetches times" }
        println("ok: above-anchor placement reuses the visible list without extra page walks")

        // Issue #141: an Auto continuous loader starts at 0x0, so the first render walk excludes
        // it from onScreenPages. Measuring it must invalidate that walk; otherwise the live-window
        // path has neither a snapshot nor a later frame that can discover the now-visible loader.
        val unsizedLive = object : ImagePage.Compose() {
            override val usesLiveWindow: Boolean get() = true
        }
        val loadingState = ImageViewerContinuousState()
        loadingState.renderer.width = 300
        loadingState.renderer.height = 600
        loadingState.fetchPage = { index -> unsizedLive.takeIf { index == 0 } }
        val capture = ImageViewerContinuousState::class.java.getDeclaredMethod("captureRenderState").apply {
            isAccessible = true
        }
        capture.invoke(loadingState)
        check(!unsizedLive.isOnScreen)
        println("ok: the repro starts with an unmeasured loader outside the render walk")
        val dirty = ImageViewerState::class.java.getDeclaredField("dirty").apply {
            isAccessible = true
        }.get(loadingState) as java.util.concurrent.atomic.AtomicBoolean
        dirty.set(false)
        unsizedLive.resize(IntSize(300, 600))
        check(dirty.get()) { "measuring a continuous live loader did not invalidate its render walk" }
        println("ok: measuring a live loader invalidates the walk that excluded it")
        capture.invoke(loadingState)
        check(unsizedLive.isOnScreen) { "the measured loader is still absent from the render walk" }
        println("ok: the next walk discovers the measured loading page")
        dirty.set(false)
        unsizedLive.resize(IntSize(300, 600))
        check(!dirty.get()) { "an unchanged Compose measurement caused redundant frame work" }
        println("ok: an unchanged measurement does not invalidate another frame")
        0
    } catch (error: Throwable) {
        error.printStackTrace()
        1
    } finally {
        unmockkAll()
    }
    kotlin.system.exitProcess(status)
}
