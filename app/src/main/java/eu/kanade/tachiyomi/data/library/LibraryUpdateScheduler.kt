package eu.kanade.tachiyomi.data.library

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Runs the entry-update half of a library update with bounded per-source parallelism.
 *
 * Entries from one source stay serial and in queue order. Letting them overlap allows one response
 * to clear or replace the Cloudflare clearance another entry just obtained, which can reopen the
 * visible challenge for every entry (issue #121). Different sources still update in parallel.
 *
 * Kept free of Android and database types so the scheduling contract can be tested directly.
 */
internal suspend fun <T> updateLibraryEntries(
    sourceGroups: List<List<T>>,
    parallelism: Int,
    update: suspend (T) -> Unit,
) {
    require(parallelism > 0) { "parallelism must be positive" }
    coroutineScope {
        val semaphore = Semaphore(parallelism)
        sourceGroups.map { sourceEntries ->
            async {
                semaphore.withPermit {
                    sourceEntries.forEach { entry ->
                        ensureActive()
                        update(entry)
                    }
                }
            }
        }
            .awaitAll()
    }
}
