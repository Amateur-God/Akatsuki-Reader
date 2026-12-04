import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.STUCK_LOAD_DEADLINE_MS
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.STUCK_REDRIVE_FRESH_WINDOW_MS
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.STUCK_REDRIVE_HARD_LIMIT
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.stuckLoadRecoveryDue
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.stuckRetryAllowed
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.stuckRetryDemandReset
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.recoveredPageAction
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
    val started = 100_000L
    check("a slow load before the deadline is left alone", !stuckLoadRecoveryDue(started + STUCK_LOAD_DEADLINE_MS - 1, started))
    check("a stranded loader recovers at the deadline", stuckLoadRecoveryDue(started + STUCK_LOAD_DEADLINE_MS, started))
    check("a missing load timestamp cannot recover", !stuckLoadRecoveryDue(100_000L, 0L))
    check("a clock rollback is not a loader stall", !stuckLoadRecoveryDue(started - 1, started))

    check("an untouched page may decode", stuckRetryAllowed(0))
    check("the last rebuild may decode", stuckRetryAllowed(STUCK_REDRIVE_HARD_LIMIT))
    check("GIVE_UP suppresses immediate re-demand", !stuckRetryAllowed(STUCK_REDRIVE_HARD_LIMIT + 1))

    val now = 200_000L
    check("first demand needs no budget reset", !stuckRetryDemandReset(now, 0L, 0L))
    check("continuous demand does not reset the ladder", !stuckRetryDemandReset(now, now - 1_000L, now - 1_000L))
    check("an exact fresh-window tie does not reset", !stuckRetryDemandReset(now, now - STUCK_REDRIVE_FRESH_WINDOW_MS, now - STUCK_REDRIVE_FRESH_WINDOW_MS))
    check("genuine absence re-arms a terminal ladder", stuckRetryDemandReset(now, now - STUCK_REDRIVE_FRESH_WINDOW_MS - 1, now - STUCK_REDRIVE_FRESH_WINDOW_MS - 1))
    check("a recent attempt prevents a fresh reset", !stuckRetryDemandReset(now, now - STUCK_REDRIVE_FRESH_WINDOW_MS - 1, now - 1_000L))

    var attempts = STUCK_REDRIVE_HARD_LIMIT + 1
    check("GIVE_UP followed by another frame stays terminal", !stuckRetryAllowed(attempts))
    if (stuckRetryDemandReset(now, now - 6_000L, now - 6_000L)) attempts = 0
    check("GIVE_UP followed by genuine absence gets a fresh ladder", stuckRetryAllowed(attempts))

    val currentRebuild = recoveredPageAction(wasCurrent = true, requeue = true)
    check(
        "a current rebuild installs, selects and queues the live replacement",
        currentRebuild.installReplacement && currentRebuild.updateCurrent && currentRebuild.queue,
    )
    val currentGiveUp = recoveredPageAction(wasCurrent = true, requeue = false)
    check(
        "GIVE_UP still installs a live current shell for fresh demand",
        currentGiveUp.installReplacement && currentGiveUp.updateCurrent && !currentGiveUp.queue,
    )
    val backgroundGiveUp = recoveredPageAction(wasCurrent = false, requeue = false)
    check(
        "a non-current GIVE_UP does not allocate or queue a replacement",
        !backgroundGiveUp.installReplacement && !backgroundGiveUp.updateCurrent && !backgroundGiveUp.queue,
    )

    val observability = File(
        "app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/HyoukanWebGpuDecodeObservability.kt",
    ).readText()
    check("the watchdog snapshots loader stalls as well as native decodes", "snapshotFeaturePageLoads()" in observability)
    check("the watchdog applies the real load deadline", "stuckLoadRecoveryDue(" in observability)
    val recovery = observability.substringAfter("private fun WebGpuViewer.recoverFeatureStall")
        .substringBefore("internal fun WebGpuViewer.destroyFeatureDecodeObservability")
    check("stall recovery holds the page-cache lock across check and action", "= synchronized(lock) {" in recovery)
    val successReset = observability.substringAfter("private fun WebGpuViewer.resetFeatureStallAttemptsForCachedSuccess")
        .substringBefore("internal fun WebGpuViewer.recordFeatureEviction")
    check(
        "success reset is atomic with cached-shell identity",
        "synchronized(lock)" in successReset && "pageInCache(page) && page.isDecoded" in successReset,
    )

    val viewer = File(
        "app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/WebGpuViewer.kt",
    ).readText()
    check("render demand observes and enforces the retry budget", "noteFeatureDemand(cachedPage)" in viewer)
    check("render demand cannot immediately undo GIVE_UP", "featureDecodeRetryAllowed(cachedPage)" in viewer)
    val startDownload = viewer.substringAfter("private fun startDownload").substringBefore("protected fun preloadPages")
    check("speculative downloads also honor GIVE_UP", "featureDecodeRetryAllowed(cachedPage)" in startDownload)
    check("loader start is timestamped", "noteFeaturePageLoadStarted(page)" in viewer)
    check("loader completion clears its timestamp", "noteFeaturePageLoadFinished(page, loadStartedAt)" in viewer)
    check(
        "the real rebuild path uses the current-shell recovery action",
        "recoveredPageAction(wasCurrent = currentPage === page, requeue = requeue)" in viewer,
    )

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
