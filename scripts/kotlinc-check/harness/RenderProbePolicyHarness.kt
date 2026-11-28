// Runs the REAL renderer/RenderProbePolicy.kt, compiled straight from the library.
//
// The page-texture readback is diagnostic only, and on PowerVR it is the thing that loses the
// session's device: the 2026-11-28 M8_4G dump dies on the exact frame its first sample resolves,
// 22 ms after a page upload that finished cleanly. This pins the rule that no copy may be encoded
// on that adapter family - the answer is `skipped`, not a different offset.

import ca.mpreg.webgpuviewer.renderer.RenderProbePolicy

private var failures = 0

private fun check(label: String, cond: Boolean) {
    if (!cond) {
        failures++
        println("FAIL: $label")
    } else {
        println("ok: $label")
    }
}

private const val POWERV = "vendor=img-tec arch=rogue device=PowerVR Rogue GE8322 desc=PowerVR Rogue Vulkan Driver"
private const val POWERV_LEGACY = "vendor=imagination technologies arch=powervr"
private const val MALI = "vendor=arm arch=mali device=Mali-G76 desc=Mali-G76"
private const val ADRENO = "vendor=qualcomm arch=adreno device=Adreno (TM) 640"

fun main() {
    check("PowerVR GE8322 never runs the readback", !RenderProbePolicy.textureReadbackAllowed(POWERV))
    check("PowerVR is recognised case-insensitively", !RenderProbePolicy.textureReadbackAllowed(POWERV.uppercase()))
    check("a legacy Imagination description is PowerVR", !RenderProbePolicy.textureReadbackAllowed(POWERV_LEGACY))
    check("a Mali device may run it", RenderProbePolicy.textureReadbackAllowed(MALI))
    check("an Adreno device may run it", RenderProbePolicy.textureReadbackAllowed(ADRENO))
    check("an unknown adapter follows the default (allowed)", RenderProbePolicy.textureReadbackAllowed("unknown"))

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
