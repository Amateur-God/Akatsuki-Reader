import ca.mpreg.webgpuviewer.renderer.closeSurfaceForRecovery
import java.io.File

/**
 * Issue #157's tombstone enters WebGpuRecovery.closeSurface on WebGPU-Render-Thread and dies in
 * native code. A lost device owns no safe GPUSurface method: detach the reference, but never call
 * close() on it. The healthy surface-recreation path must retain its real close().
 */
fun main() {
    var closes = 0
    closeSurfaceForRecovery(deviceLost = true) { closes++ }
    check(closes == 0) { "A lost device's surface was closed" }
    println("ok: recovery abandons a lost device's surface without calling close")

    closeSurfaceForRecovery(deviceLost = false) { closes++ }
    check(closes == 1) { "Ordinary recreation did not close its old surface" }
    println("ok: ordinary surface recreation still closes the old surface")

    closeSurfaceForRecovery(deviceLost = false) { throw IllegalStateException("close failed") }
    println("ok: an ordinary close failure remains best-effort")

    val recovery = File(
        "external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/renderer/" +
            "WebGpuRecovery.kt",
    ).readText()
    val closeBody = recovery.substringAfter("private fun closeSurface()")
        .substringBefore("internal suspend fun pumpSurfaceTeardown")
    check("closeSurfaceForRecovery(WebGpuRenderer.deviceLost)" in closeBody) {
        "WebGpuRecovery.closeSurface does not use the lost-device gate"
    }
    check("previous?.close()" in closeBody) { "The healthy close path was removed" }
    println("ok: WebGpuRecovery.closeSurface uses the gate before previous.close()")
}
