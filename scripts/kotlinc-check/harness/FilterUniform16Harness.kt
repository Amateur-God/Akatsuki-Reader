// Runs the REAL Android-free 16-byte filter-uniform packing used by FilterUniform16.

import ca.mpreg.webgpuviewer.filter.FILTER_UNIFORM_BYTES
import ca.mpreg.webgpuviewer.filter.packBrightnessContrast
import ca.mpreg.webgpuviewer.filter.packFilterUniform16
import ca.mpreg.webgpuviewer.filter.packGrayscale
import ca.mpreg.webgpuviewer.filter.packHlg
import ca.mpreg.webgpuviewer.filter.packSharpen
import java.nio.ByteBuffer
import java.nio.ByteOrder

private var failures = 0

private fun check(label: String, condition: Boolean) {
    if (!condition) {
        failures++
        println("FAIL: $label")
    } else {
        println("ok: $label")
    }
}

private fun packedWith(pack: (ByteBuffer) -> Unit): Pair<List<Float>, Int> {
    val buffer = ByteBuffer.allocateDirect(FILTER_UNIFORM_BYTES).order(ByteOrder.nativeOrder())
    pack(buffer)
    val limit = buffer.limit()
    return List(4) { buffer.float } to limit
}

private fun packed(vararg values: Float): Pair<List<Float>, Int> = packedWith { buffer ->
    packFilterUniform16(buffer) { values.forEach { putFloat(it) } }
}

fun main() {
    // Generic helper behavior stays pinned independently of the per-filter layouts.
    val brightnessContrast = packed(0.25f, 1.5f)
    check("brightness/contrast keeps its two floats and zero padding", brightnessContrast.first == listOf(0.25f, 1.5f, 0f, 0f))

    val grayscale = packed(0.4f)
    check("grayscale keeps its float and three zero floats", grayscale.first == listOf(0.4f, 0f, 0f, 0f))

    val hlg = packed(-1.25f, 1.75f)
    check("HLG keeps exposure/gamma and zero padding", hlg.first == listOf(-1.25f, 1.75f, 0f, 0f))

    val sharpen = packed(1.2f)
    check("sharpen keeps amount and three zero floats", sharpen.first == listOf(1.2f, 0f, 0f, 0f))

    check("every pack is flipped to the original 16-byte GPU write", listOf(brightnessContrast, grayscale, hlg, sharpen).all { it.second == 16 })

    // These are the exact Android-free payload functions called by the four production filters.
    val filterBrightnessContrast = packedWith { packBrightnessContrast(it, 0.25f, 1.5f) }
    check(
        "FilterBrightnessContrast writes brightness first, contrast second, then zero padding",
        filterBrightnessContrast.first == listOf(0.25f, 1.5f, 0f, 0f),
    )

    val filterGrayscale = packedWith { packGrayscale(it, 0.4f) }
    check(
        "FilterGrayscale writes saturation first, then zero padding",
        filterGrayscale.first == listOf(0.4f, 0f, 0f, 0f),
    )

    val filterHlg = packedWith { packHlg(it, -1.25f, 1.75f) }
    check(
        "FilterHlg writes exposure first, gamma second, then zero padding",
        filterHlg.first == listOf(-1.25f, 1.75f, 0f, 0f),
    )

    val filterSharpen = packedWith { packSharpen(it, 1.2f) }
    check(
        "FilterSharpen writes amount first, then zero padding",
        filterSharpen.first == listOf(1.2f, 0f, 0f, 0f),
    )

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
