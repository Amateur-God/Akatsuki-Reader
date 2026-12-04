import android.content.res.Resources
import android.util.DisplayMetrics
import android.util.Log
import androidx.webgpu.GPUDevice
import ca.mpreg.webgpuviewer.renderer.WebGpuRenderer
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import ca.mpreg.webgpuviewer.viewer.ImageViewerState
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll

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

fun main() {
    val status = try {
        mockAndroidLogging()
        mockDisplayResources()
        // The real companion initializer fails soft without Dawn. Install a boundary device so the
        // real TileRenderer companion can answer its timestamp-capability query afterwards.
        WebGpuRenderer.requestTileCache(false)
        WebGpuRenderer.device = GPUDevice::class.java.getDeclaredConstructor().newInstance()
        WebGpuRenderer.initError = IllegalStateException("Offline constructor harness")

        val state = ImageViewerState()
        check(!state.enableTiles) { "The disabled cache must reach the real TileRenderer" }
        repeat(100) { state.invalidate() }
        println("ok: cache-disabled paged construction tolerates repeated pre-collection invalidation")

        val continuous = ImageViewerContinuousState()
        check(!continuous.enableTiles) { "The continuous viewer inherits the same cache policy" }
        continuous.invalidate()
        println("ok: cache-disabled continuous construction invalidates safely")

        WebGpuRenderer.requestTileCache(true)
        val cached = ImageViewerState()
        check(cached.enableTiles) { "An enabled cache must remain enabled" }
        cached.invalidate()
        println("ok: cache-enabled construction preserves ordinary renderer behavior")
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
