import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.shouldFadeDecodedReplacement
import java.io.File

private var failures = 0

private fun check(label: String, condition: Boolean) {
    if (condition) {
        println("ok: $label")
    } else {
        failures++
        println("FAIL: $label")
    }
}

fun main() {
    check(
        "an on-screen Compose loader is replaced without a background veil",
        !shouldFadeDecodedReplacement(oldWasOnScreen = true, fromPreview = false, oldWasComposePlaceholder = true),
    )
    check(
        "a streaming preview never gets a second fade",
        !shouldFadeDecodedReplacement(oldWasOnScreen = true, fromPreview = true, oldWasComposePlaceholder = false),
    )
    check(
        "an off-screen replacement never fades",
        !shouldFadeDecodedReplacement(oldWasOnScreen = false, fromPreview = false, oldWasComposePlaceholder = false),
    )
    check(
        "a non-Compose on-screen replacement retains upstream fading",
        shouldFadeDecodedReplacement(oldWasOnScreen = true, fromPreview = false, oldWasComposePlaceholder = false),
    )

    val viewer = File(
        "app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/WebGpuViewer.kt",
    ).readText()
    check(
        "both decoded swap paths use the same presentation decision",
        viewer.split("shouldFadeDecodedReplacement(").size - 1 == 2,
    )

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
