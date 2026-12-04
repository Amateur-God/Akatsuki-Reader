import android.util.Log
import androidx.webgpu.GPUTexture
import androidx.webgpu.GPUTextureView
import androidx.webgpu.TextureFormat
import ca.mpreg.webgpuviewer.renderer.Image
import ca.mpreg.webgpuviewer.renderer.Mipmap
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

private data class FakeLevel(val mipmap: Mipmap, val view: GPUTextureView)

private fun level(width: Int, height: Int, scale: Float): FakeLevel {
    val texture = mockk<GPUTexture>()
    val view = mockk<GPUTextureView>()
    val mipmap = mockk<Mipmap>()
    every { mipmap.width } returns width
    every { mipmap.height } returns height
    every { mipmap.scale } returns scale
    every { mipmap.tilesize } returns width
    every { mipmap.tilesCols } returns 1
    every { mipmap.tilesRows } returns 1
    every { mipmap.format } returns TextureFormat.RGBA8Unorm
    every { mipmap.tilesInRect(any(), any(), any(), any()) } returns listOf(
        Mipmap.TileRect(texture, view, 0, 0, width, height),
    )
    return FakeLevel(mipmap, view)
}

fun main() {
    val status = try {
        mockAndroidLogging()
        val base = level(1_400, 2_000, 1f)
        val half = level(700, 1_000, 0.5f)
        val quarter = level(350, 500, 0.25f)
        val constructor = Image::class.java.getDeclaredConstructor(
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Float::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        val image = constructor.newInstance(1_400, 2_000, false, 0f)
        image.mipmaps += base.mipmap
        image.mipmaps += half.mipmap
        image.mipmaps += quarter.mipmap
        val dst = mockk<GPUTexture>()
        every { dst.width } returns 800
        every { dst.height } returns 1_280

        fun drawnView(scale: Float) = image.prepareTilesForRender(dst, 0f, 0f, scale).single().view

        check(drawnView(0.6f) === half.view) { "0.6x must sample the half-resolution level" }
        println("ok: 0.6x selects the half-resolution mip instead of aliasing the base")
        check(drawnView(0.3f) === quarter.view) { "0.3x must sample the quarter-resolution level" }
        println("ok: 0.3x selects the quarter-resolution mip")
        check(drawnView(0.9f) === base.view) { "0.9x must stay on the base level" }
        println("ok: 0.9x keeps full detail")
        check(drawnView(1.4f) === base.view) { "magnification must stay on the base level" }
        println("ok: magnification keeps the base level")
        0
    } catch (error: Throwable) {
        error.printStackTrace()
        1
    } finally {
        unmockkAll()
    }
    kotlin.system.exitProcess(status)
}
