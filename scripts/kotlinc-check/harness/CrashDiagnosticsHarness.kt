import eu.kanade.tachiyomi.crash.CrashDeviceDiagnostics
import java.io.File

private var failures = 0

private fun check(name: String, condition: Boolean) {
    if (condition) println("ok: $name") else {
        failures++
        println("FAIL: $name")
    }
}

fun main() {
    val rendered = CrashDeviceDiagnostics(
        board = "pineapple",
        supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
        nativeHeapAllocatedBytes = 9L * 1024 * 1024,
        nativeHeapFreeBytes = 3L * 1024 * 1024,
    ).render()
    check("board is included", "Device board: pineapple" in rendered)
    check("ABI list is included", "Supported ABIs: arm64-v8a, armeabi-v7a" in rendered)
    check("64-bit process is included", "64-bit process: true" in rendered)
    check("native heap is included", "Native heap: 9MB allocated / 3MB free" in rendered)

    val fallback = CrashDeviceDiagnostics().render()
    check("missing board is explicit", "Device board: unknown" in fallback)
    check("missing ABIs are explicit", "Supported ABIs: unknown" in fallback)
    check("missing native heap is explicit", "Native heap: unknown" in fallback)
    check("32-bit ABIs do not claim a 64-bit process", "64-bit process: false" in
        CrashDeviceDiagnostics(supportedAbis = listOf("armeabi-v7a")).render())

    val dump = File("app/src/main/java/eu/kanade/tachiyomi/util/CrashLogUtil.kt").readText()
    val crash = File("app/src/main/java/eu/kanade/tachiyomi/crash/GlobalExceptionHandler.kt").readText()
    check("manual dumps take a fresh crash-time snapshot", "CrashDiagnostics.freshDebugInfo(context)" in dump)
    check("uncaught crashes take a fresh crash-time snapshot", "CrashDiagnostics.freshDebugInfo(applicationContext)" in crash)

    if (failures > 0) kotlin.system.exitProcess(1)
    println("CrashDiagnosticsHarness: all checks passed")
}
