// Harness for the reader/download upscale gate (issue #183: reading must not compete with
// background download upscaling). Run with scripts/kotlinc-check/run-harness.sh ReaderUpscaleGate.
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import upscale.app.ReaderUpscaleGate

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
    if (!ok) failures++
}

fun main() = runBlocking {
    // No reader open: background upscaling is not delayed at all.
    check(
        "no reader runs immediately",
        withTimeoutOrNull(1_000) { ReaderUpscaleGate.awaitNoReaders() } != null,
        true,
    )

    // One reader open: the rewrite waits until it closes.
    ReaderUpscaleGate.readerOpened()
    var released = false
    val waiter = launch {
        ReaderUpscaleGate.awaitNoReaders()
        released = true
    }
    delay(50)
    check("waits while a reader is open", released, false)
    ReaderUpscaleGate.readerClosed()
    waiter.join()
    check("continues when the reader closes", released, true)

    // More than one reader (a recreated activity overlapping briefly) still holds it.
    ReaderUpscaleGate.readerOpened()
    ReaderUpscaleGate.readerOpened()
    var releasedAgain = false
    val secondWaiter = launch {
        ReaderUpscaleGate.awaitNoReaders()
        releasedAgain = true
    }
    delay(50)
    ReaderUpscaleGate.readerClosed()
    delay(50)
    check("one remaining reader keeps it waiting", releasedAgain, false)
    ReaderUpscaleGate.readerClosed()
    secondWaiter.join()
    check("continues after the last reader closes", releasedAgain, true)

    // Unbalanced closes (an activity destroyed twice, or a crash cleanup) never go below zero.
    ReaderUpscaleGate.readerClosed()
    ReaderUpscaleGate.readerClosed()
    check("count never goes negative", ReaderUpscaleGate.openReaders.value, 0)

    if (failures > 0) {
        println("$failures check(s) failed")
        kotlin.system.exitProcess(1)
    }
    println("all checks passed")
}
