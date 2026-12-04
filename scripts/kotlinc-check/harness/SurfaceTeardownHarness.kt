// Runs the REAL Android-free surface teardown policy from the renderer.

import ca.mpreg.webgpuviewer.renderer.SurfaceTeardownPolicy
import ca.mpreg.webgpuviewer.renderer.shouldDrainSurface

private var failures = 0

private fun check(label: String, condition: Boolean) {
    if (!condition) {
        failures++
        println("FAIL: $label")
    } else {
        println("ok: $label")
    }
}

fun main() {
    run {
        val policy = SurfaceTeardownPolicy()
        val events = mutableListOf<String>()
        // The ViewerSurface finally block calls onSurfaceDestroyed, then cleanup.
        policy.onSurfaceDestroyed { events += "detach" }
        policy.cleanup({ events += "detach" }, { events += "cleanup" })
        check("detach happens before native cleanup", events == listOf("detach", "cleanup"))
        check("the repeated call does not drain twice", events.count { it == "detach" } == 1)
    }

    run {
        val policy = SurfaceTeardownPolicy()
        val events = mutableListOf<String>()
        // A direct cleanup takes the same path even without a surface callback.
        policy.cleanup({ events += "detach" }, { events += "cleanup" })
        policy.cleanup({ events += "detach" }, { events += "cleanup" })
        check("direct cleanup also detaches first", events == listOf("detach", "cleanup", "cleanup"))
        check("direct repeated cleanup drains only once", events.count { it == "detach" } == 1)

        policy.reset(surfaceValid = false)
        policy.onSurfaceDestroyed { events += "detach" }
        check("an invalid surface cannot re-arm a destroyed lifecycle", events.count { it == "detach" } == 1)

        policy.reset(surfaceValid = true)
        policy.onSurfaceDestroyed { events += "detach" }
        check("a valid new lifecycle is allowed to detach again", events.count { it == "detach" } == 2)
    }

    check("an idle render loop adds no drain wait", !shouldDrainSurface(isOnRenderThread = false, frameInFlight = false))
    check("an active frame is drained off the render thread", shouldDrainSurface(false, frameInFlight = true))
    check("the render thread never deadlocks itself with a drain", !shouldDrainSurface(true, frameInFlight = true))

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
