import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.PriorityDecodeQueue
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.decodePriorityFor
import java.io.File

private class FakePage(val name: String)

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
    val queue = PriorityDecodeQueue<FakePage> { it.name }
    val current = FakePage("current")
    val visible = FakePage("visible beyond old preload")
    val demanded = FakePage("new render-demand shell")
    val preload = FakePage("old preload")
    queue.enqueue(preload, decodePriorityFor(false, false, false, 1, 1), false)
    queue.enqueue(demanded, decodePriorityFor(false, false, true, 6, 1), true)
    queue.enqueue(visible, decodePriorityFor(false, true, true, 3, 1), true)
    queue.enqueue(current, decodePriorityFor(true, true, true, 0, 1), true)
    check("a newly exposed page outranks the old preload window", queue.pop() === current)
    check("an on-screen page follows the current page", queue.pop() === visible)
    check("a newly demanded shell follows on-screen pages", queue.pop() === demanded)
    check("the old speculative preload drains last", queue.pop() === preload)

    val repeated = PriorityDecodeQueue<FakePage> { it.name }
    val first = FakePage("first")
    val second = FakePage("second")
    repeated.enqueue(first, 800, true)
    repeated.enqueue(second, 800, true)
    repeated.enqueue(first, 800, true)
    check("an identical re-offer does not churn renderer-demand order", repeated.pop() === second)
    check("the identical re-offer remains deduplicated", repeated.pop() === first && repeated.isEmpty())

    val reprioritized = PriorityDecodeQueue<FakePage> { it.name }
    val moving = FakePage("moving")
    val other = FakePage("other")
    reprioritized.enqueue(moving, 900, true)
    reprioritized.enqueue(other, 800, true)
    reprioritized.enqueue(moving, 729, false)
    check("a genuine priority decrease updates competing entries", reprioritized.pop() === other)
    check("the demoted page remains queued once", reprioritized.pop() === moving && reprioritized.isEmpty())

    val viewer = File(
        "app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/WebGpuViewer.kt",
    ).readText()
    val fetch = viewer.substringAfter("fetchPage = fetch@{ index ->").substringBefore("onTap = { offset ->")
    check("the current render fetch requeues its reader page", "preloadPage(anchor, prioritize = true)" in fetch)
    check("a render walk queues the page it reaches", "preloadPage(page, prioritize = true)" in fetch)

    val preloadPath = viewer.substringAfter("protected fun preloadPage(").substringBefore("private fun resetQueues(")
    check(
        "decoded render fetches skip demand tracking and retry lookups",
        "if (!renderDemandWorkNeeded(cachedPage.isDecoded)) return" in preloadPath,
    )

    val scheduling = File(
        "app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/HyoukanWebGpuScheduling.kt",
    ).readText()
    check("real on-screen visibility feeds decode priority", "isOnScreen = page.imagePage.isOnScreen" in scheduling)

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
