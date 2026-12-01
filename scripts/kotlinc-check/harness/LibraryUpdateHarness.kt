// Harness for the library update's per-source scheduling contract (issue #121).
// Run with scripts/kotlinc-check/run-harness.sh LibraryUpdate.
import eu.kanade.tachiyomi.data.library.updateLibraryEntries
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
    if (!ok) failures++
}

fun main() = runBlocking {
    var sameSourceActive = 0
    var sameSourceMax = 0
    val completed = mutableListOf<Int>()
    updateLibraryEntries(listOf(listOf(1, 2, 3)), parallelism = 5) { entry ->
        sameSourceActive++
        sameSourceMax = maxOf(sameSourceMax, sameSourceActive)
        delay(20)
        completed += entry
        sameSourceActive--
    }
    check("one source never overlaps entries", sameSourceMax, 1)
    check("one source keeps queue order", completed, listOf(1, 2, 3))

    var crossSourceActive = 0
    var crossSourceMax = 0
    updateLibraryEntries(listOf(listOf("A1", "A2"), listOf("B1", "B2")), parallelism = 5) {
        crossSourceActive++
        crossSourceMax = maxOf(crossSourceMax, crossSourceActive)
        delay(20)
        crossSourceActive--
    }
    check("different sources still overlap", crossSourceMax, 2)

    var boundedActive = 0
    var boundedMax = 0
    updateLibraryEntries((1..7).map { listOf(it) }, parallelism = 3) {
        boundedActive++
        boundedMax = maxOf(boundedMax, boundedActive)
        delay(20)
        boundedActive--
    }
    check("source parallelism is bounded", boundedMax, 3)

    println(if (failures == 0) "\nALL PASS" else "\n$failures FAILURES")
    if (failures > 0) kotlin.system.exitProcess(1)
}
