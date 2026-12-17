package eu.kanade.tachiyomi.data.library

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Runs the entry-update half of a library update with bounded parallelism, globally and per source.
 *
 * [parallelism] caps how many entries update at once overall, [perSourceParallelism] how many of
 * one source's entries update at once. The default of one entry per source keeps the original
 * contract: entries from one source stay serial and in queue order, and only different sources
 * overlap. Letting them overlap used to allow one response to clear or replace the Cloudflare
 * clearance another entry just obtained, reopening the visible challenge for every entry
 * (issue #121); the interceptor now reuses a clearance it did not send instead of deleting it, so
 * a small per-source allowance no longer causes that loop.
 *
 * A permit is held for one entry, never for a whole source. Holding one for an entire source made
 * the update last as long as the largest source's serial chain, and a library concentrated in a
 * single source updated one entry at a time (issue #181).
 *
 * Kept free of Android and database types so the scheduling contract can be tested directly.
 */
internal suspend fun <T> updateLibraryEntries(
    sourceGroups: List<List<T>>,
    parallelism: Int,
    perSourceParallelism: Int = 1,
    update: suspend (T) -> Unit,
) {
    require(parallelism > 0) { "parallelism must be positive" }
    require(perSourceParallelism > 0) { "perSourceParallelism must be positive" }
    coroutineScope {
        val globalPermits = Semaphore(parallelism)

        if (perSourceParallelism == 1) {
            // One walker per source, so that source's entries stay strictly in queue order. The
            // global permit is taken per entry: releasing it between entries lets the other
            // sources in instead of waiting for this source's whole chain.
            sourceGroups.map { entries ->
                async {
                    entries.forEach { entry ->
                        globalPermits.withPermit {
                            ensureActive()
                            update(entry)
                        }
                    }
                }
            }
                .awaitAll()
            return@coroutineScope
        }

        val sourcePermits = sourceGroups.map { Semaphore(perSourceParallelism) }

        // Round-robin: entry N of every source before entry N+1 of any of them, so a large source
        // cannot hold the queue while the others wait for it to finish. Within a source the order
        // entries finish in is no longer defined once they overlap.
        val queue = ArrayDeque<Pair<Semaphore, T>>()
        val longestGroup = sourceGroups.maxOfOrNull { it.size } ?: 0
        for (index in 0 until longestGroup) {
            sourceGroups.forEachIndexed { sourceIndex, entries ->
                val entry = entries.getOrNull(index) ?: return@forEachIndexed
                queue.add(sourcePermits[sourceIndex] to entry)
            }
        }

        queue.map { (sourcePermit, entry) ->
            async {
                // The source permit first: an entry waiting for its own source must not also hold
                // one of the global permits another source could be using.
                sourcePermit.withPermit {
                    globalPermits.withPermit {
                        ensureActive()
                        update(entry)
                    }
                }
            }
        }
            .awaitAll()
    }
}
