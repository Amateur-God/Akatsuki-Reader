// Runs the REAL generation-keyed device cache (compiled straight from the library's
// renderer/GenerationCache.kt).
//
// Every device-bound object in the renderer - samplers, bind-group layouts, pipeline layouts,
// uniform buffers, query sets - is cached in one of these. The 2026-11-29 M8_4G dump is why:
// after a device rebuild those fields still held handles from the retired device, Dawn rejected
// the bind group (`[Sampler] is associated with [Device]`), the command buffer became invalid,
// and PowerVR lost the replacement device on that submit. Thirteen losses in nineteen seconds,
// no page ever drawn.
//
// The rule this asserts is the whole contract: a cached object is reused only while the
// generation that built it is current.

import ca.mpreg.webgpuviewer.renderer.GenerationCache

private var failures = 0

private fun check(label: String, cond: Boolean) {
    if (!cond) {
        failures++
        println("FAIL: $label")
    } else {
        println("ok: $label")
    }
}

private class Token(val name: String, val generation: Long)

fun main() {
    var generation = 0L
    var builds = 0
    val cache = GenerationCache({ generation }) {
        builds++
        Token("t$builds", generation)
    }

    // --- reuse while the device is the same --------------------------------------------------
    val first = cache.get()
    check("first read builds once", builds == 1 && first.generation == 0L)
    check("a second read reuses it", cache.get() === first && builds == 1)
    check("willBuild is false while the generation stands", !cache.willBuild)

    // --- a device rebuild invalidates the object ---------------------------------------------
    generation = 1
    check("a new generation is announced as a build", cache.willBuild)
    val second = cache.get()
    check("the rebuilt object is a different instance", second !== first)
    check("it was built on the new generation", second.generation == 1L && builds == 2)
    check("and it is reused from then on", cache.get() === second && builds == 2)

    // --- going backwards is still a move (fresh instance after process reinit) ----------------
    generation = 0
    val third = cache.get()
    check("a generation move in either direction rebuilds", third !== second && builds == 3)

    // --- an explicit clear forces the next read to build -------------------------------------
    cache.clear()
    check("clear() reports a build", cache.willBuild)
    val fourth = cache.get()
    check("after clear the object is fresh", fourth !== third && builds == 4)

    // --- a throwing factory must not leave the old object looking current --------------------
    var throwNext = true
    val fragile = GenerationCache({ generation }) {
        if (throwNext) error("factory refused")
        Token("fragile", generation)
    }
    check(
        "a throwing first build propagates",
        runCatching { fragile.get() }.isFailure,
    )
    throwNext = false
    check(
        "and the cache is still empty afterwards, so the next read retries",
        fragile.willBuild && fragile.get().name == "fragile",
    )

    // --- two caches over one generation are independent --------------------------------------
    val a = GenerationCache({ generation }) { Token("a", generation) }
    val b = GenerationCache({ generation }) { Token("b", generation) }
    val a1 = a.get()
    val b1 = b.get()
    check("separate caches build their own objects", a1 !== b1)
    generation = 2
    check("both rebuild together", a.get() !== a1 && b.get() !== b1)

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
