import ca.mpreg.webgpuviewer.renderer.ImageMipPolicy

private var failures = 0
private fun check(label: String, condition: Boolean) {
    if (condition) println("ok: $label") else {
        failures++
        println("FAIL: $label")
    }
}

fun main() {
    var width = 960
    var height = 1376
    var levels = 1
    while (ImageMipPolicy.shouldBuildNextLevel(width, height)) {
        width /= 2
        height /= 2
        levels++
    }
    check("an ordinary page builds a complete chain to the 8px floor", levels == 7)
    check("a narrow final level stops the chain", !ImageMipPolicy.shouldBuildNextLevel(15, 32))
    check("a short final level stops the chain", !ImageMipPolicy.shouldBuildNextLevel(32, 15))
    check("the 16px boundary still produces one more level", ImageMipPolicy.shouldBuildNextLevel(16, 16))

    check("1.0x selects base", ImageMipPolicy.levelForScale(1f, 4) == 0)
    check("0.9x selects base", ImageMipPolicy.levelForScale(0.9f, 4) == 0)
    check("0.6x selects level 1", ImageMipPolicy.levelForScale(0.6f, 4) == 1)
    check("0.5x selects level 1", ImageMipPolicy.levelForScale(0.5f, 4) == 1)
    check("0.3x selects level 2", ImageMipPolicy.levelForScale(0.3f, 4) == 2)
    check("selection clamps to the resident chain", ImageMipPolicy.levelForScale(0.01f, 2) == 1)
    check("zero scale is safe", ImageMipPolicy.levelForScale(0f, 4) == 0)
    check("negative scale is safe", ImageMipPolicy.levelForScale(-1f, 4) == 0)
    check("NaN scale is safe", ImageMipPolicy.levelForScale(Float.NaN, 4) == 0)
    check("infinite scale is safe", ImageMipPolicy.levelForScale(Float.POSITIVE_INFINITY, 4) == 0)

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
