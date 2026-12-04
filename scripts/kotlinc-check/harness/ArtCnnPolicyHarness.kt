import ca.mpreg.webgpuviewer.renderer.ARTCNN_HALO
import ca.mpreg.webgpuviewer.renderer.ARTCNN_SCALE
import ca.mpreg.webgpuviewer.renderer.artCnnFits
import ca.mpreg.webgpuviewer.renderer.artCnnOutputSize

private var failures = 0

private fun check(label: String, condition: Boolean) {
    if (condition) println("ok: $label") else {
        failures++
        println("FAIL: $label")
    }
}

fun main() {
    check("the network doubles resolution", ARTCNN_SCALE == 2f)
    check("its input halo is eight texels", ARTCNN_HALO == 8)
    check("a 256 block becomes 512", artCnnOutputSize(256) == 512)
    check("a one-pixel block becomes two", artCnnOutputSize(1) == 2)
    check("zero has zero output", artCnnOutputSize(0) == 0)
    check("a fitting block is accepted", artCnnFits(256, 512))
    check("an over-cap block is refused", !artCnnFits(257, 512))
    check("zero is refused", !artCnnFits(0, 512))
    check("negative input is refused", !artCnnFits(-1, 512))
    check("a zero device cap is refused", !artCnnFits(256, 0))
    if (failures > 0) error("$failures case(s) failed")
    println("ALL PASS")
}
