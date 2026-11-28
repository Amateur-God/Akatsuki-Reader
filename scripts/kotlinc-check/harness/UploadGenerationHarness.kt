// Runs the REAL adoption gate from app/.../viewer/webgpu/WebGpuUploadGeneration.kt.
//
// This is the rule that decides whether a finished page upload belongs to the device that is
// current now. The regression it pins is the 2026-11-28 PowerVR report: after the swapchain
// ladder rebuilt the device, every page decode logged
//   "WebGPU device generation mismatch: page=0, old generation=0, current=1; resetting."
// and the reader stayed blank. The "old generation" was not an old device at all - it was the
// page shell's default, because adoption was the only thing that ever stamped it. A page decoded
// after the rebuild was therefore rejected exactly like one decoded before it, forever.
//
// The function is pure (no Android import), so this harness links the decision that runs rather
// than a copy.

import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.uploadIsOnCurrentDevice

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
    // --- the ordinary case ---------------------------------------------------------------------
    check(
        "an upload that started and ended on the current device adopts",
        uploadIsOnCurrentDevice(3, 3, 3),
    )
    check(
        "the first device (generation 0) is a device, not a sentinel",
        uploadIsOnCurrentDevice(0, 0, 0),
    )

    // --- the regression: a page decoded after a rebuild must adopt -----------------------------
    // This is the case that was broken. The viewer counter had already moved to 1 while the page
    // was still zero-by-default, so the old comparison (page != viewer) called a live upload
    // stale and installed an ErrorPage nothing would ever retry.
    check(
        "an upload wholly on the replacement device adopts",
        uploadIsOnCurrentDevice(1, 1, 1),
    )
    check(
        "a page decoded after a later rebuild adopts on that generation",
        uploadIsOnCurrentDevice(7, 7, 7),
    )

    // --- stale textures are still rejected ----------------------------------------------------
    check(
        "an upload finished before the rebuild is rejected",
        !uploadIsOnCurrentDevice(0, 0, 1),
    )
    check(
        "an upload finished many generations ago is rejected",
        !uploadIsOnCurrentDevice(2, 2, 9),
    )
    check(
        "a rebuild that landed during the upload is rejected even though it ends current",
        !uploadIsOnCurrentDevice(2, 3, 3),
    )
    check(
        "a rebuild during upload is rejected even if the second half was not current",
        !uploadIsOnCurrentDevice(2, 3, 4),
    )
    check(
        "the comparison is exact, not an ordering",
        !uploadIsOnCurrentDevice(5, 5, 4),
    )

    // --- the rule the old gate got wrong ------------------------------------------------------
    // Expressed as the exact old expression, to show it is what failed the post-rebuild page:
    // page-generation-default 0 vs a viewer counter that had moved to 1.
    val pageDefault = 0L
    val viewerCounterAfterRebuild = 1L
    check(
        "the old page-vs-viewer comparison would reject a page uploaded after the rebuild",
        pageDefault != viewerCounterAfterRebuild,
    )
    check(
        "the replacement rule accepts that same page when the upload saw the live device",
        uploadIsOnCurrentDevice(1, 1, 1),
    )

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}
