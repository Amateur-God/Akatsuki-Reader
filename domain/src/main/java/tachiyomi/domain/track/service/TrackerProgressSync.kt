package tachiyomi.domain.track.service

import tachiyomi.domain.track.model.Track
import kotlin.math.abs

object TrackerProgressSync {

    private const val EPSILON = 0.01

    fun hasMismatch(tracks: List<Track>): Boolean {
        if (tracks.size < 2) return false
        val max = tracks.maxOfOrNull { it.lastChapterRead } ?: return false
        return tracks.any { abs(it.lastChapterRead - max) > EPSILON }
    }

    fun mismatchedIds(tracks: List<Track>): Set<Long> {
        if (tracks.size < 2) return emptySet()
        val max = tracks.maxOfOrNull { it.lastChapterRead } ?: return emptySet()
        return tracks.filter { abs(it.lastChapterRead - max) > EPSILON }.map { it.trackerId }.toSet()
    }

    // INKUMI --> Key mismatches by (trackerId, accountId) for multi-account trackers like AniList.
    fun mismatchedKeys(tracks: List<Track>): Set<Pair<Long, String>> {
        if (tracks.size < 2) return emptySet()
        val max = tracks.maxOfOrNull { it.lastChapterRead } ?: return emptySet()
        return tracks
            .filter { abs(it.lastChapterRead - max) > EPSILON }
            .map { it.trackerId to it.accountId }
            .toSet()
    }
    // INKUMI <--

    fun hasError(tracks: List<Track>, errorTrackerIds: Set<Long>): Boolean {
        if (tracks.isEmpty()) return false
        return errorTrackerIds.isNotEmpty()
    }

    fun preferredValue(
        tracks: List<Track>,
        preferredId: Long?,
        preferredAccountId: String? = null,
    ): Double? {
        if (preferredId == null) return null
        val matching = tracks.filter { it.trackerId == preferredId }
        if (matching.isEmpty()) return null
        val preferred = if (!preferredAccountId.isNullOrBlank()) {
            matching.find { it.accountId == preferredAccountId } ?: matching.first()
        } else {
            matching.first()
        }
        return preferred.lastChapterRead
    }

    fun resolvePreferredTrack(
        tracks: List<Track>,
        preferredTrackerId: Long?,
        preferredAccountId: String? = null,
    ): Track? {
        if (tracks.isEmpty()) return null
        if (preferredTrackerId != null) {
            if (!preferredAccountId.isNullOrBlank()) {
                tracks.find {
                    it.trackerId == preferredTrackerId && it.accountId == preferredAccountId
                }?.let { return it }
            }
            tracks.find { it.trackerId == preferredTrackerId }?.let { return it }
        }
        return tracks.maxByOrNull { it.lastChapterRead }
    }

    fun shouldHighlightMismatch(
        tracks: List<Track>,
        preferredId: Long?,
        preferredAccountId: String? = null,
    ): Boolean {
        if (preferredId == null) return false
        val matching = tracks.filter { it.trackerId == preferredId }
        if (matching.isEmpty()) return false
        val preferred = if (!preferredAccountId.isNullOrBlank()) {
            matching.find { it.accountId == preferredAccountId } ?: matching.first()
        } else {
            matching.first()
        }
        val max = tracks.maxOfOrNull { it.lastChapterRead } ?: return false
        return abs(preferred.lastChapterRead - max) > EPSILON
    }

    fun maxProgress(tracks: List<Track>): Double = tracks.maxOfOrNull { it.lastChapterRead } ?: 0.0
}
