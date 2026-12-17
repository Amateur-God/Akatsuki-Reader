// Harness for the native inference priority gate (issue #183: the reader slows down while
// downloads upscale). Run with scripts/kotlinc-check/run-harness.sh InferencePriority.
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import upscale.native.InferencePriority
import upscale.native.PriorityInferenceGate

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
    if (!ok) failures++
}

fun main() = runBlocking {
    // Background work is still exclusive: a second download page never infers alongside the first.
    run {
        val gate = PriorityInferenceGate()
        val hold = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        var secondEntered = false
        val first = launch {
            gate.withPermit(InferencePriority.BACKGROUND) {
                started.complete(Unit)
                hold.await()
            }
        }
        started.await()
        val second = launch {
            gate.withPermit(InferencePriority.BACKGROUND) { secondEntered = true }
        }
        delay(50)
        check("second background page waits for the first", secondEntered, false)
        hold.complete(Unit)
        first.join()
        second.join()
        check("second background page runs after release", secondEntered, true)
    }

    // A reader that arrives while background pages are queued is served first.
    run {
        val gate = PriorityInferenceGate()
        val order = mutableListOf<String>()
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val first = launch {
            gate.withPermit(InferencePriority.BACKGROUND) {
                firstStarted.complete(Unit)
                releaseFirst.await()
                order += "bg-running"
            }
        }
        firstStarted.await()
        val queued = (1..3).map { index ->
            launch { gate.withPermit(InferencePriority.BACKGROUND) { order += "bg$index" } }
        }
        delay(50) // let the background waiters park in the queue
        val reader = launch { gate.withPermit(InferencePriority.READER) { order += "reader" } }
        delay(50)
        releaseFirst.complete(Unit)
        first.join()
        reader.join()
        queued.forEach { it.join() }
        check("the running background page is not preempted", order.firstOrNull(), "bg-running")
        check("reader is served before any queued background page", order.getOrNull(1), "reader")
        check("every background page still runs", order.count { it.startsWith("bg") }, 4)
    }

    // Readers keep their own arrival order, and background work is not starved once they end.
    run {
        val gate = PriorityInferenceGate()
        val order = mutableListOf<String>()
        val hold = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        launch {
            gate.withPermit(InferencePriority.READER) {
                started.complete(Unit)
                hold.await()
            }
        }
        started.await()
        val readers = (1..2).map { index ->
            launch { gate.withPermit(InferencePriority.READER) { order += "reader$index" } }
        }
        delay(50)
        val background = launch { gate.withPermit(InferencePriority.BACKGROUND) { order += "bg" } }
        delay(50)
        hold.complete(Unit)
        readers.forEach { it.join() }
        background.join()
        check("reader order is FIFO and background follows", order, listOf("reader1", "reader2", "bg"))
    }

    if (failures > 0) {
        println("$failures check(s) failed")
        kotlin.system.exitProcess(1)
    }
    println("all checks passed")
}
