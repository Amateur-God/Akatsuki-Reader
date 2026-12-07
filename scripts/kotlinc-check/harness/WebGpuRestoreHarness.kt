import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.CONTINUOUS_ZOOM_OUT_FLOOR
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.ReadingPositionSaveGate
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.resolveContinuousMinScale
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.resolveContinuousRestingScale
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.resolveContinuousZoomLock
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.restoreTargetIndex
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.restoreTargetReady
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.shouldMoveToRestoreTarget

private var failures = 0
private fun check(label: String, condition: Boolean) {
    if (condition) println("ok: $label") else {
        failures++
        println("FAIL: $label")
    }
}

fun main() {
    check("fine-grained page wins", restoreTargetIndex(2, 7, 12) == 7)
    check("missing anchor falls back", restoreTargetIndex(2, null, 12) == 2)
    check("stale anchor falls back", restoreTargetIndex(2, 99, 12) == 2)
    check("requested page is clamped", restoreTargetIndex(99, null, 12) == 11)
    check("empty chapter has no target", restoreTargetIndex(2, 7, 0) == -1)
    check("matching shell stays put", !shouldMoveToRestoreTarget(1, 7, 1, 7))
    check("saved page replaces shell", shouldMoveToRestoreTarget(1, 2, 1, 7))
    check("saved chapter replaces shell", shouldMoveToRestoreTarget(1, 7, 2, 7))
    check("missing shell is replaced", shouldMoveToRestoreTarget(null, null, 1, 7))
    check(
        "continuous restores from a measured placeholder",
        restoreTargetReady(true, decoded = false, error = false, 1080, 1920),
    )
    check(
        "unmeasured placeholder is not ready",
        !restoreTargetReady(true, decoded = false, error = false, 0, 0),
    )
    check("decoded paged target is ready", restoreTargetReady(false, decoded = true, error = false, 0, 0))
    check("error paged target is ready", restoreTargetReady(false, decoded = false, error = true, 0, 0))
    check(
        "paged zoom waits for decoded geometry",
        !restoreTargetReady(false, decoded = false, error = false, 1080, 1920),
    )

    val gate = ReadingPositionSaveGate(500)
    check("first save writes", gate.shouldSave(1, 1_000, force = false))
    check("rapid save coalesces", !gate.shouldSave(1, 1_100, force = false))
    check("forced final save writes", gate.shouldSave(1, 1_101, force = true))
    check("chapter change writes", gate.shouldSave(2, 1_102, force = false))
    check("interval writes", gate.shouldSave(2, 1_602, force = false))
    check("clock rollback writes", gate.shouldSave(2, 900, force = false))

    check("disable zoom out locks the strip to its fitted width", resolveContinuousZoomLock(zoomOutDisabled = true))
    check("the default lets the strip be pulled out", !resolveContinuousZoomLock(zoomOutDisabled = false))
    check(
        "a locked strip settles at the width it is fitted at",
        resolveContinuousMinScale(zoomOutDisabled = true, homeScale = 1f) == 0f,
    )
    check(
        "an unlocked strip settles at the zoom-out floor",
        resolveContinuousMinScale(zoomOutDisabled = false, homeScale = 1f) == CONTINUOUS_ZOOM_OUT_FLOOR,
    )
    check(
        "the zoom-out floor never rises above the width the strip is fitted at",
        resolveContinuousMinScale(zoomOutDisabled = false, homeScale = 0.05f) == 0.05f,
    )
    check(
        "a locked strip below its width is pulled back",
        resolveContinuousRestingScale(zoomOutDisabled = true, homeScale = 1f, scale = 0.4f) == 1f,
    )
    check(
        "an unlocked strip keeps the zoom it was left at",
        resolveContinuousRestingScale(zoomOutDisabled = false, homeScale = 1f, scale = 0.4f) == 0.4f,
    )

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
