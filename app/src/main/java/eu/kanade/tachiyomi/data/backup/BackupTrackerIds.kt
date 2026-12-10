package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import kotlinx.coroutines.flow.Flow

/**
 * Reduces a stream of backup entries to the set of tracker sync-ids they refer to, one entry at a
 * time.
 *
 * Restore reads a backup entry by entry so a large library is never resident in the heap; the
 * pre-restore validation used to decode the whole file instead, which moved the allocation the
 * streaming restore avoids straight back into the path. Validation needs the trackers and the
 * sources, not the entries, so it takes the same entry-at-a-time route and keeps only what the
 * check is about.
 *
 * The result is a set of sync-ids, bounded by the number of trackers the app knows about rather
 * than by the size of the library.
 */
suspend fun Flow<BackupManga>.collectTrackerSyncIds(): Set<Int> {
    val syncIds = mutableSetOf<Int>()
    collect { entry ->
        entry.tracking.forEach { syncIds += it.syncId }
    }
    return syncIds
}
