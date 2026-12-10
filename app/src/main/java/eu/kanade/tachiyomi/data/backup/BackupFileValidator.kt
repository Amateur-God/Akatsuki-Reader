package eu.kanade.tachiyomi.data.backup

import android.content.Context
import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CancellationException
import mihon.app.di.globalAppGraph
import tachiyomi.domain.source.service.SourceManager

@Inject
@SingleIn(AppScope::class)
class BackupFileValidator(
    private val context: Context,

    private val sourceManager: SourceManager = globalAppGraph.sourceManager,
    private val trackerManager: TrackerManager = globalAppGraph.trackerManager,
) {

    /**
     * Checks for critical backup file data.
     *
     * Neither the sources nor the trackers need the library in memory. The sources come from the
     * backup's metadata - the fields outside the repeated entry list, which [BackupDecoder.decodeMetadata]
     * reads without decoding a single entry. The trackers are a handful of ints per entry, so the
     * entries are walked one at a time with [BackupDecoder.decodeEntries] and reduced to their sync
     * ids with [collectTrackerSyncIds], the same entry-at-a-time route a restore takes.
     *
     * Reading a whole library's entries instead - which is what [BackupDecoder.decode] does -
     * materialised every custom cover in the file at once and put the creation-time out-of-memory
     * straight back after the writer had just stopped doing it (issue #129).
     *
     * @return List of missing sources or missing trackers.
     */
    suspend fun validate(uri: Uri): Results {
        val decoder = BackupDecoder(context)
        val backup = try {
            decoder.decodeMetadata(uri).backup
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(e)
        }

        val sources = backup.backupSources.associate { it.sourceId to it.name }
        val missingSources = sources
            .filter { sourceManager.get(it.key) == null }
            .values.map {
                val id = it.toLongOrNull()
                if (id == null) {
                    it
                } else {
                    sourceManager.getOrStub(id).toString()
                }
            }
            .distinct()
            .sorted()

        val trackerIds = try {
            decoder.decodeEntries(uri).collectTrackerSyncIds()
        } catch (e: CancellationException) {
            // A cancelled validation is not a corrupt backup.
            throw e
        } catch (e: Exception) {
            // The metadata read already succeeded, so the file is at least shaped like a backup.
            // A failure while walking the entries is reported the same way the metadata failure is.
            throw IllegalStateException(e)
        }

        val missingTrackers = trackerIds
            .mapNotNull { trackerManager.get(it.toLong()) }
            .filter { !it.isLoggedIn }
            .map { it.name }
            .distinct()
            .sorted()

        return Results(missingSources, missingTrackers)
    }

    data class Results(
        val missingSources: List<String>,
        val missingTrackers: List<String>,
    )
}
