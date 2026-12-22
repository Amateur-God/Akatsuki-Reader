package tachiyomi.domain.chapter.repository

import kotlinx.coroutines.flow.Flow
import tachiyomi.domain.chapter.service.ChapterCounts
import tachiyomi.domain.manga.model.Manga

// AK -->
/**
 * The stored chapter counts of each series (series_counts.sq), and the queue of series to recount. Database
 * triggers fill the queue; RefreshSeriesCounts empties it.
 */
interface SeriesCountsRepository {

    /**
     * Emits whenever something the counts are made from may have changed. Writes to the stored counts and their queue
     * never make it emit, so recounting cannot wake the recount again.
     */
    fun changes(): Flow<Unit>

    /** What there is to do, read without writing anything. */
    suspend fun pending(): SeriesCountsPending

    /** Queues every series for a recount and records [rulesVersion] as the one they will be made with. */
    suspend fun markAll(rulesVersion: Long)

    /** Queues the series that have gained chapters since the last call, and the merged entries they belong to. */
    suspend fun markNewChapters()

    /** Series claimed for a recount and not yet finished, up to [limit]. */
    suspend fun getClaimed(limit: Long): List<Long>

    /** Claims up to [limit] queued series, library series first. Returns how many were claimed. */
    suspend fun claim(limit: Long): Long

    /** The series, or null when it no longer exists. */
    suspend fun getSeries(mangaId: Long): Manga?

    /** The last time any of the series' chapters was read, 0 when never, leaving out its excluded scanlators. */
    suspend fun getLastRead(mangaId: Long, merged: Boolean): Long

    /** Stores each of [counts] and ends its series' claim, all in one transaction. */
    suspend fun saveAll(counts: List<SeriesCounts>)

    /** Ends the series' claim without storing anything: it no longer exists, or could not be counted. */
    suspend fun finish(mangaId: Long)
}

/**
 * [rulesVersion]: the counting rules the stored counts were made with, -1 before any were made. [newChapters]: chapters
 * were added since the last recount. [queued]: series are waiting to be recounted.
 */
data class SeriesCountsPending(
    val rulesVersion: Long,
    val newChapters: Boolean,
    val queued: Boolean,
)

/**
 * One series' stored counts: [merged] with the smart scanlator merge on, [uploads] with it off, both as
 * [tachiyomi.domain.chapter.service.countVisibleChapters] counts the chapter list. The dates are the latest over the
 * series' chapters, excluded scanlators left out, as stock Komikku's library view has them.
 */
data class SeriesCounts(
    val mangaId: Long,
    val merged: ChapterCounts,
    val uploads: ChapterCounts,
    val latestUpload: Long,
    val fetchedAt: Long,
    val lastRead: Long,
)
// AK <--
