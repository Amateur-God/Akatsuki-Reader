package eu.kanade.tachiyomi.ui.manga

/**
 * A library entry that can prove a related series is the same series, independent of its title.
 * [sourceId] + [url] identifies a manga from the same source, not merely a display-name match.
 */
data class SequelPrequelSourceReference(
    val sourceId: Long,
    val url: String,
    val mangaId: Long,
)

/**
 * A tracker binding on an in-library entry. [remoteId] is the tracker's own series id; [remoteUrl]
 * is only an exact-URL fallback when a tracker cannot expose a numeric id.
 */
data class SequelPrequelTrackedReference(
    val trackerId: Long,
    val remoteId: Long,
    val mangaId: Long,
    val remoteUrl: String = "",
)

data class SequelPrequelLibrarySnapshot(
    val sourceReferences: List<SequelPrequelSourceReference> = emptyList(),
    val trackedReferences: List<SequelPrequelTrackedReference> = emptyList(),
)

/**
 * Returns the in-library manga id only when [url] / [trackerId] / [trackerRemoteId] identify an
 * actual series, or [sourceId] + [url] identifies a series from the current source. Titles are
 * deliberately not inputs: two series can have exactly the same name.
 */
fun matchingSequelPrequelMangaId(
    url: String,
    trackerId: Long?,
    trackerRemoteId: Long?,
    sourceId: Long?,
    snapshot: SequelPrequelLibrarySnapshot,
): Long? {
    if (url.isNotBlank() && sourceId != null) {
        snapshot.sourceReferences.firstOrNull { reference ->
            reference.sourceId == sourceId && reference.url == url
        }?.let { return it.mangaId }
    }

    if (trackerId != null) {
        if (trackerRemoteId != null && trackerRemoteId != 0L) {
            snapshot.trackedReferences.firstOrNull { reference ->
                reference.trackerId == trackerId && reference.remoteId == trackerRemoteId
            }?.let { return it.mangaId }
        }

        if (url.isNotBlank()) {
            snapshot.trackedReferences.firstOrNull { reference ->
                reference.trackerId == trackerId && reference.remoteUrl == url
            }?.let { return it.mangaId }
        }
    }

    return null
}

/** Stable render key; title is intentionally not part of identity for the in-library check. */
fun sequelPrequelEntryKey(relationName: String, url: String): String = "$relationName\u0000$url"
