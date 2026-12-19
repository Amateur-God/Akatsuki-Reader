package eu.kanade.tachiyomi.data.library

import java.util.concurrent.ConcurrentHashMap

/**
 * Per-source wall-clock totals for one library update, so a multi-hour run can be attributed
 * from logcat instead of guessed at (issue #181).
 *
 * Entries update concurrently: [record] runs from several coroutines at once, so the map is
 * concurrent and each source's counters are only touched inside [ConcurrentHashMap.compute].
 *
 * Kept free of Android and database types so the arithmetic can be asserted directly
 * (`scripts/kotlinc-check/harness/LibraryUpdateTimingsHarness.kt`).
 */
internal class UpdateTimings {

    data class SourceTiming(
        val sourceId: Long,
        val entries: Int,
        val totalMs: Long,
        val slowestMs: Long,
    )

    private class Counters(
        var entries: Int = 0,
        var totalMs: Long = 0,
        var slowestMs: Long = 0,
    )

    private val bySource = ConcurrentHashMap<Long, Counters>()

    fun record(sourceId: Long, elapsedMs: Long) {
        val bounded = elapsedMs.coerceAtLeast(0)
        bySource.compute(sourceId) { _, current ->
            val counters = current ?: Counters()
            counters.entries++
            counters.totalMs += bounded
            counters.slowestMs = maxOf(counters.slowestMs, bounded)
            counters
        }
    }

    fun isEmpty(): Boolean = bySource.isEmpty()

    /** Slowest source first: the first line read should be the one most worth blaming. */
    fun report(): List<SourceTiming> = bySource.entries
        .map { (sourceId, counters) ->
            SourceTiming(sourceId, counters.entries, counters.totalMs, counters.slowestMs)
        }
        .sortedByDescending { it.totalMs }
}
