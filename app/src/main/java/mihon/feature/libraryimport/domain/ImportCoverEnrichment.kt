package mihon.feature.libraryimport.domain

import eu.kanade.tachiyomi.data.track.core.TrackerId
import kotlinx.coroutines.CancellationException
import tachiyomi.domain.importer.model.ImportSession

/** Fills covers omitted by MangaBaka's site export without replacing any other session state. */
object ImportCoverEnrichment {

    private const val MANGABAKA_SOURCE = "mangabaka"

    fun hasMissingCovers(session: ImportSession): Boolean =
        session.sourceId == MANGABAKA_SOURCE && session.entries.any { it.coverUrl.isNullOrBlank() }

    /**
     * Fetches and saves missing covers one at a time. [saveCover] must be an atomic entry-level
     * repository update: a whole-session write could undo a skip/import decision made meanwhile.
     * A failed image leaves its shell usable and does not stop the remaining lookups.
     */
    suspend fun enrich(
        session: ImportSession,
        fetchCover: suspend (Long) -> String?,
        saveCover: suspend (sessionId: String, entryId: String, coverUrl: String) -> Unit,
        onError: (remoteId: Long, error: Exception) -> Unit = { _, _ -> },
    ) {
        if (!hasMissingCovers(session)) return
        session.entries.filter { it.coverUrl.isNullOrBlank() }.forEach { entry ->
            val remoteId = entry.trackingLinks.firstOrNull { it.trackerId == TrackerId.MANGABAKA }?.remoteId
                ?: return@forEach
            val coverUrl = try {
                fetchCover(remoteId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(remoteId, e)
                null
            }
            if (!coverUrl.isNullOrBlank()) {
                saveCover(session.id, entry.id, coverUrl)
            }
        }
    }
}
