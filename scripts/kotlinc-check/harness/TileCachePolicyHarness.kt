// Runs the REAL tile-cache policy, compiled straight from renderer/TileCachePolicy.kt.
// PowerVR follows the host preference exactly like every other adapter.

import ca.mpreg.webgpuviewer.renderer.TileCachePolicy
import ca.mpreg.webgpuviewer.renderer.resolveTileCacheBudget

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
private const val MALI = "vendor=arm arch=mali device=Mali-G76 desc=Mali-G76"
private const val ADRENO = "vendor=qualcomm arch=adreno device=Adreno (TM) 640"

fun main() {
    // --- PowerVR follows upstream's preference ----------------------------------------------
    check("PowerVR can turn the cache on", TileCachePolicy.isEnabled(true, POWERV))
    check("PowerVR can turn the cache off", !TileCachePolicy.isEnabled(false, POWERV))
    check("PowerVR is recognised by its vendor id", TileCachePolicy.isPowerVr(POWERV))
    check("PowerVR is recognised case-insensitively", TileCachePolicy.isPowerVr(POWERV.uppercase()))
    check(
        "a plain Imagination description is PowerVR",
        TileCachePolicy.isPowerVr("vendor=imagination technologies"),
    )
    check(
        "a description with only the rogue architecture is PowerVR",
        TileCachePolicy.isPowerVr("arch=rogue"),
    )

    // --- the host preference on every other adapter -----------------------------------------
    check("the advanced switch can turn the cache off on Mali", !TileCachePolicy.isEnabled(false, MALI))
    check("Mali keeps the cache when the switch is on", TileCachePolicy.isEnabled(true, MALI))
    check("Adreno keeps the cache when the switch is on", TileCachePolicy.isEnabled(true, ADRENO))
    check("an unknown adapter follows the switch", TileCachePolicy.isEnabled(true, "unknown"))
    check("a non-PowerVR description is not mistaken for one", !TileCachePolicy.isPowerVr(MALI))

    // --- low-memory budget publication (issue #132) ------------------------------------------
    val nominal = 16L * 1024 * 1024
    val shrunk = nominal / 2
    check(
        "republishing the nominal budget cannot undo a low-memory shrink",
        resolveTileCacheBudget(nominal, nominal, shrunk) == shrunk,
    )
    check(
        "an unset host budget also preserves the active shrink",
        resolveTileCacheBudget(0L, nominal, shrunk) == shrunk,
    )
    check(
        "a genuinely lower host budget still shrinks",
        resolveTileCacheBudget(shrunk / 2, nominal, shrunk) == shrunk / 2,
    )
    check(
        "a second low-memory response can shrink further",
        resolveTileCacheBudget(shrunk / 2, nominal, shrunk) == shrunk / 2,
    )
    check(
        "clearing the saved low-memory marker permits restoration",
        resolveTileCacheBudget(nominal, null, shrunk) == nominal,
    )
    check(
        "ordinary budgets are clamped at zero",
        resolveTileCacheBudget(-1L, null, 10L) == 0L,
    )

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
