// Runs the REAL WebGpuUploadPace (compiled straight from app/.../WebGpuUploadPace.kt).
//
// The throttle exists because the 2026-11-30 M8_4G dumps show a burst-driven failure: a chapter
// open or a fast scroll loses the device on nearly every upload, while a session that settles
// reads with zero losses. Two clocks - a floor between uploads, a longer floor after a loss -
// and the second one only exists if the loss is actually stamped, so that path is asserted too.

import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuUploadPace

private var failures = 0

private fun check(label: String, cond: Boolean) {
    if (!cond) {
        failures++
        println("FAIL: $label")
    } else {
        println("ok: $label")
    }
}

fun main() {
    // Fresh state: no upload and no loss yet, so nothing to wait for.
    check("other adapters are never throttled", WebGpuUploadPace.delayMs(10_000L, powerVr = false) == 0L)
    check("no history means no wait", WebGpuUploadPace.delayMs(10_000L, powerVr = true) == 0L)

    // An upload just happened: the next one waits out the floor, and no further.
    WebGpuUploadPace.noteUploadStarted(10_000L)
    check("immediately after an upload the floor applies", WebGpuUploadPace.delayMs(10_000L, true) == 250L)
    check("half the floor remains half", WebGpuUploadPace.delayMs(10_125L, true) == 125L)
    check("the floor elapses exactly", WebGpuUploadPace.delayMs(10_250L, true) == 0L)
    check("past the floor is also free", WebGpuUploadPace.delayMs(11_000L, true) == 0L)

    // A loss while uploads were flowing: the longer floor wins over the short one.
    WebGpuUploadPace.noteDeviceLoss(10_300L)
    check("a loss just after an upload waits the long floor", WebGpuUploadPace.delayMs(10_300L, true) == 1_500L)
    check("the long floor wins over the short one", WebGpuUploadPace.delayMs(10_400L, true) == 1_400L)
    check("the short floor does not reappear inside the long one", WebGpuUploadPace.delayMs(11_000L, true) == 800L)
    check("the long floor elapses", WebGpuUploadPace.delayMs(11_800L, true) == 0L)

    // A later loss replaces the earlier stamp rather than extending it indefinitely.
    WebGpuUploadPace.noteDeviceLoss(12_000L)
    check("a newer loss restarts the long floor", WebGpuUploadPace.delayMs(12_100L, true) == 1_400L)

    // Wall-clock going backwards must never produce a negative delay.
    WebGpuUploadPace.noteUploadStarted(20_000L)
    check("a clock adjustment is not a negative delay", WebGpuUploadPace.delayMs(19_000L, true) == 0L)

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}
