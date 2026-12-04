// Runs the REAL diagnostic strike-record state machine from WebGpuHealthPolicy.kt.
// These counts are field-report data only; renderer selection never reads them.

import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.SessionFacts
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.SessionVerdict
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuHealthPolicy
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuHealthPolicy.Record
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.sessionVerdict

private var failures = 0

private fun check(label: String, cond: Boolean) {
    if (!cond) {
        failures++
        println("FAIL: $label")
    } else {
        println("ok: $label")
    }
}

private const val BUILD = "1.25.3-12000"
private const val OTHER_BUILD = "1.25.3-11981"

private fun record(strikes: Int, build: String? = BUILD) = Record(strikes = strikes, build = build)

private fun apply(record: Record, facts: SessionFacts): Record =
    if (sessionVerdict(facts) == SessionVerdict.HEALTHY) {
        WebGpuHealthPolicy.afterHealthySession(record)
    } else {
        WebGpuHealthPolicy.afterStrike(record, BUILD)
    }

private fun chapterToTheEnd() = SessionFacts(
    deadAtExit = false,
    surfaceParks = 0,
    decodedPages = 40,
    durationMs = 600_000L,
    anyPageDrawn = true,
    presentedFrames = 12_000,
    deviceLosses = 0,
)

private fun blackScreen() = SessionFacts(
    deadAtExit = false,
    surfaceParks = 0,
    decodedPages = 6,
    durationMs = 9_000L,
    anyPageDrawn = false,
    presentedFrames = 0,
    deviceLosses = 0,
)

fun main() {
    check("a fresh record has zero strikes", WebGpuHealthPolicy.strikesForBuild(WebGpuHealthPolicy.EMPTY, BUILD) == 0)
    val once = WebGpuHealthPolicy.afterStrike(WebGpuHealthPolicy.EMPTY, BUILD)
    val twice = WebGpuHealthPolicy.afterStrike(once, BUILD)
    check("one degraded session records one strike", once.strikes == 1)
    check("two degraded sessions record two strikes", twice.strikes == 2)

    var capped = WebGpuHealthPolicy.EMPTY
    repeat(50) { capped = WebGpuHealthPolicy.afterStrike(capped, BUILD) }
    check("the diagnostic count is capped at two", capped.strikes == 2)

    val foreign = record(strikes = 2, build = OTHER_BUILD)
    check("a foreign count is discarded", WebGpuHealthPolicy.shouldDiscard(foreign, BUILD))
    check("a foreign count reads as zero", WebGpuHealthPolicy.strikesForBuild(foreign, BUILD) == 0)
    val nextAfterForeign = WebGpuHealthPolicy.afterStrike(foreign, BUILD)
    check("a strike after a foreign count starts at one", nextAfterForeign.strikes == 1)
    check("a strike re-tags the record", nextAfterForeign.build == BUILD)

    val untagged = record(strikes = 2, build = null)
    check("an untagged count is discarded", WebGpuHealthPolicy.shouldDiscard(untagged, BUILD))
    check("an untagged count reads as zero", WebGpuHealthPolicy.strikesForBuild(untagged, BUILD) == 0)
    check("an empty record is not worth erasing", !WebGpuHealthPolicy.shouldDiscard(WebGpuHealthPolicy.EMPTY, BUILD))
    check("this build's record is kept", !WebGpuHealthPolicy.shouldDiscard(record(strikes = 1), BUILD))
    check("a newer build's record is discarded too", WebGpuHealthPolicy.shouldDiscard(record(2, "1.25.4-13001"), BUILD))
    check("a negative count reads as zero", WebGpuHealthPolicy.strikesForBuild(record(-3), BUILD) == 0)

    check("an unclean marker from this build counts", WebGpuHealthPolicy.uncleanSessionCounts(BUILD, BUILD))
    check("an unclean marker from another build does not", !WebGpuHealthPolicy.uncleanSessionCounts(OTHER_BUILD, BUILD))
    check("no unclean marker does not count", !WebGpuHealthPolicy.uncleanSessionCounts(null, BUILD))

    val cleared = WebGpuHealthPolicy.afterHealthySession(record(strikes = 2))
    check("a clean session clears the count", WebGpuHealthPolicy.strikesForBuild(cleared, BUILD) == 0)
    val empty = WebGpuHealthPolicy.EMPTY
    check("a clean empty session does not allocate", WebGpuHealthPolicy.afterHealthySession(empty) === empty)
    check("a clean session after a foreign count returns empty", WebGpuHealthPolicy.afterHealthySession(foreign) == WebGpuHealthPolicy.EMPTY)
    check("a reset returns the empty record", WebGpuHealthPolicy.afterReset() == WebGpuHealthPolicy.EMPTY)
    check("the loss threshold is three", WebGpuHealthPolicy.SESSION_LOSS_STRIKE_THRESHOLD == 3)

    var scenario = WebGpuHealthPolicy.EMPTY
    repeat(50) { scenario = apply(scenario, chapterToTheEnd()) }
    check("fifty healthy chapters leave no diagnostic strikes", scenario.strikes == 0)

    scenario = apply(WebGpuHealthPolicy.EMPTY, blackScreen())
    check("one black screen records one strike", scenario.strikes == 1)
    scenario = apply(scenario, blackScreen())
    check("two black screens record two strikes", scenario.strikes == 2)
    check("a new build does not inherit the old diagnostic count", WebGpuHealthPolicy.strikesForBuild(scenario, "1.25.3-12001") == 0)

    var forgiving = apply(WebGpuHealthPolicy.EMPTY, blackScreen())
    forgiving = apply(forgiving, chapterToTheEnd())
    forgiving = apply(forgiving, blackScreen())
    check("a healthy session makes the diagnostic count consecutive", forgiving.strikes == 1)

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
