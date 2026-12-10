import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.replaceSpreadReference
import java.io.File

private var failures = 0

private fun check(name: String, condition: Boolean) {
    if (condition) println("ok: $name") else {
        failures++
        println("FAIL: $name")
    }
}

fun main() {
    val events = mutableListOf<String>()
    val first = Any()
    val second = Any()
    replaceSpreadReference(
        current = first,
        replacement = second,
        install = { events += "install" },
        cleanup = { events += "cleanup" },
    )
    check("replacement installs before old cleanup", events == listOf("install", "cleanup"))

    events.clear()
    replaceSpreadReference(
        current = first,
        replacement = first,
        install = { events += "install" },
        cleanup = { events += "cleanup" },
    )
    check("identical spread is a no-op", events.isEmpty())

    events.clear()
    replaceSpreadReference(
        current = first,
        replacement = null,
        install = { events += "install-null" },
        cleanup = { events += "cleanup" },
    )
    check("clearing a spread cleans the old one", events == listOf("install-null", "cleanup"))

    val viewer = File("app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/WebGpuViewer.kt").readText()
    val translation = File("app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/WebGpuTranslation.kt").readText()
    check("spread replacement uses the cleanup helper", "replaceSpreadPage(page, spread)" in viewer)
    check("single-page fallback uses the cleanup helper", "replaceSpreadPage(page, null)" in viewer)
    check("translation invalidation uses the cleanup helper", "replaceSpreadPage(page, null)" in translation)

    if (failures > 0) kotlin.system.exitProcess(1)
    println("SpreadLifecycleHarness: all checks passed")
}
