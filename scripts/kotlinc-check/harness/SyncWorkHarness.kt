// Harness for resume-triggered sync failures. Run with scripts/kotlinc-check/run-harness.sh SyncWork.
import eu.kanade.tachiyomi.data.sync.runSyncWork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
    if (!ok) failures++
}

fun main() = runBlocking {
    var successfulCalls = 0
    val successFailures = mutableListOf<Throwable>()
    runSyncWork(
        work = { successfulCalls++ },
        onFailure = successFailures::add,
    )
    check("successful sync runs once", successfulCalls, 1)
    check("successful sync has no failure", successFailures, emptyList<Throwable>())

    val ordinary = java.io.IOException("server unavailable")
    val ordinaryFailures = mutableListOf<Throwable>()
    runSyncWork(
        work = { throw ordinary },
        onFailure = ordinaryFailures::add,
    )
    check("ordinary exception reaches failure handler", ordinaryFailures, listOf(ordinary))

    val oom = OutOfMemoryError("backup allocation failed")
    val oomFailures = mutableListOf<Throwable>()
    var escapedOom: Throwable? = null
    try {
        runSyncWork(
            work = { throw oom },
            onFailure = oomFailures::add,
        )
    } catch (error: Throwable) {
        escapedOom = error
    }
    check("OOM does not escape sync worker", escapedOom, null)
    check("OOM reaches failure handler", oomFailures, listOf(oom))

    val childOom = OutOfMemoryError("child backup allocation failed")
    val childOomFailures = mutableListOf<Throwable>()
    var escapedChildOom: Throwable? = null
    try {
        runSyncWork(
            work = {
                coroutineScope {
                    launch(Dispatchers.Default) {
                        throw childOom
                    }
                }
            },
            onFailure = childOomFailures::add,
        )
    } catch (error: Throwable) {
        escapedChildOom = error
    }
    check("child-coroutine OOM does not escape sync worker", escapedChildOom, null)
    check("child-coroutine OOM reaches failure handler", childOomFailures.size, 1)

    val fatal = LinkageError("native library mismatch")
    val fatalFailures = mutableListOf<Throwable>()
    var escapedFatal: Throwable? = null
    try {
        runSyncWork(
            work = { throw fatal },
            onFailure = fatalFailures::add,
        )
    } catch (error: Throwable) {
        escapedFatal = error
    }
    check("unrelated fatal error still escapes", escapedFatal, fatal)
    check("unrelated fatal error is not reported as sync failure", fatalFailures, emptyList<Throwable>())

    println(if (failures == 0) "\nALL PASS" else "\n$failures FAILURES")
    if (failures > 0) kotlin.system.exitProcess(1)
}
