// Harness for the per-source library update timing report (issue #181).
// Run with scripts/kotlinc-check/run-harness.sh LibraryUpdateTimings.
import eu.kanade.tachiyomi.data.library.UpdateTimings
import kotlin.concurrent.thread

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
    if (!ok) failures++
}

fun main() {
    val empty = UpdateTimings()
    check("an empty run is empty", empty.isEmpty(), true)
    check("an empty run reports nothing", empty.report(), emptyList<UpdateTimings.SourceTiming>())

    val timings = UpdateTimings()
    timings.record(1, 100)
    timings.record(2, 50)
    timings.record(1, 300)
    val report = timings.report()
    check("sources are counted separately", report.map { it.sourceId }, listOf(1L, 2L))
    check("totals sum per source", report[0].totalMs, 400L)
    check("entries count per source", report[0].entries, 2)
    check("the slowest entry is kept", report[0].slowestMs, 300L)
    check("a single entry keeps its own time", report[1].totalMs, 50L)

    timings.record(2, 400)
    check("order follows the total, not arrival", timings.report().map { it.sourceId }, listOf(2L, 1L))

    val negative = UpdateTimings()
    negative.record(3, -40)
    check("a clock that went backwards records zero", negative.report().single().totalMs, 0L)

    val concurrent = UpdateTimings()
    (1..8).map {
        thread {
            repeat(1_000) { concurrent.record(7, 1) }
        }
    }.forEach { it.join() }
    val concurrentReport = concurrent.report().single()
    check("concurrent records are not lost", concurrentReport.entries, 8_000)
    check("concurrent totals are not lost", concurrentReport.totalMs, 8_000L)

    println(if (failures == 0) "\nALL PASS" else "\n$failures FAILURES")
    if (failures > 0) kotlin.system.exitProcess(1)
}
