import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.canEvictViewerPage
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.estimatedResidentImageBytes

private var failures = 0

private fun check(label: String, condition: Boolean) {
    if (condition) {
        println("ok: $label")
    } else {
        failures++
        println("FAIL: $label")
    }
}

private fun evictable(
    reference: Boolean = false,
    keep: Boolean = false,
    current: Boolean = false,
    pinned: Boolean = false,
    onScreen: Boolean = false,
    inFlight: Boolean = false,
) = canEvictViewerPage(reference, keep, current, pinned, onScreen, inFlight)

fun main() {
    check("an ordinary off-screen idle page is evictable", evictable())
    check("the reference page is protected", !evictable(reference = true))
    check("the page being handed out is protected", !evictable(keep = true))
    check("the current page is protected", !evictable(current = true))
    check("transition-pinned content is protected", !evictable(pinned = true))
    check("another on-screen page is protected", !evictable(onScreen = true))
    check("an active download or native decode is protected", !evictable(inFlight = true))
    check("visible in-flight content is protected together", !evictable(onScreen = true, inFlight = true))

    check("an off-screen decoded page still has a byte cost", estimatedResidentImageBytes(100, 200, true) > 0L)
    check(
        "RGBA plus the mip chain is estimated",
        estimatedResidentImageBytes(100, 200, true) == 106_666L,
    )
    check(
        "a Compose placeholder without a captured image costs no decoded-page bytes",
        estimatedResidentImageBytes(720, 4_096, false) == 0L,
    )
    check(
        "a captured Compose placeholder has a real texture cost",
        estimatedResidentImageBytes(720, 4_096, true) > 0L,
    )
    check("invalid dimensions have no byte cost", estimatedResidentImageBytes(0, 200, true) == 0L)

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
