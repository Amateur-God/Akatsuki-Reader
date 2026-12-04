import ca.mpreg.webgpuviewer.viewer.ContinuousPagePipeline
import ca.mpreg.webgpuviewer.viewer.continuousPagePipeline

private var failures = 0
private fun check(label: String, condition: Boolean) {
    if (condition) println("ok: $label") else {
        failures++
        println("FAIL: $label")
    }
}

fun main() {
    check(
        "tile rendering attaches stencil and selects masked pipelines",
        continuousPagePipeline(true) == ContinuousPagePipeline.MASKED,
    )
    check(
        "cache-free rendering omits stencil and selects unmasked pipelines",
        continuousPagePipeline(false) == ContinuousPagePipeline.UNMASKED,
    )
    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
