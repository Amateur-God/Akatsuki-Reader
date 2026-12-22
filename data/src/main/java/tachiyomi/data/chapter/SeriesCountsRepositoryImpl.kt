package tachiyomi.data.chapter

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tachiyomi.data.Database
import tachiyomi.data.DatabaseHandler
import tachiyomi.data.manga.MangaMapper
import tachiyomi.domain.chapter.repository.SeriesCounts
import tachiyomi.domain.chapter.repository.SeriesCountsPending
import tachiyomi.domain.chapter.repository.SeriesCountsRepository
import tachiyomi.domain.manga.model.Manga

// AK -->
class SeriesCountsRepositoryImpl(
    private val handler: DatabaseHandler,
) : SeriesCountsRepository {

    override fun changes(): Flow<Unit> {
        return handler.subscribeToOne { series_countsQueries.changes() }.map { }
    }

    override suspend fun pending(): SeriesCountsPending {
        return handler.awaitOne {
            series_countsQueries.pending { rulesVersion, newChapters, queued ->
                SeriesCountsPending(rulesVersion, newChapters == 1L, queued == 1L)
            }
        }
    }

    override suspend fun markAll(rulesVersion: Long) {
        handler.await(inTransaction = true) {
            series_countsQueries.ensureState()
            series_countsQueries.markAll()
            series_countsQueries.setRulesVersion(rulesVersion)
        }
    }

    override suspend fun markNewChapters() {
        // One transaction, so no chapter can be added between marking the new ones and moving the mark past them
        handler.await(inTransaction = true) {
            series_countsQueries.ensureState()
            series_countsQueries.markNewChapters()
            series_countsQueries.markNewChaptersMerged()
            series_countsQueries.advanceSeen()
        }
    }

    override suspend fun getClaimed(limit: Long): List<Long> {
        return handler.awaitList { series_countsQueries.getClaimed(limit) }
    }

    override suspend fun claim(limit: Long): Long {
        return handler.await { series_countsQueries.claim(limit).value }
    }

    override suspend fun getSeries(mangaId: Long): Manga? {
        return handler.awaitOneOrNull { mangasQueries.getMangaById(mangaId, MangaMapper::mapManga) }
    }

    override suspend fun getLastRead(mangaId: Long, merged: Boolean): Long {
        return handler.awaitOne {
            if (merged) series_countsQueries.lastReadMerged(mangaId) else series_countsQueries.lastRead(mangaId)
        }
    }

    override suspend fun saveAll(counts: List<SeriesCounts>) {
        if (counts.isEmpty()) return
        // One transaction for the batch, so the library, which follows series_counts, updates once per batch
        handler.await(inTransaction = true) {
            counts.forEach { counts -> save(counts) }
        }
    }

    private fun Database.save(counts: SeriesCounts) {
        series_countsQueries.upsert(
            mangaId = counts.mangaId,
            total = counts.merged.total,
            readCount = counts.merged.read,
            bookmarkCount = counts.merged.bookmarked,
            bookmarkReadCount = counts.merged.bookmarkedRead,
            totalUploads = counts.uploads.total,
            readUploads = counts.uploads.read,
            bookmarkUploads = counts.uploads.bookmarked,
            bookmarkReadUploads = counts.uploads.bookmarkedRead,
            latestUpload = counts.latestUpload,
            fetchedAt = counts.fetchedAt,
            lastRead = counts.lastRead,
        )
        series_countsQueries.finish(counts.mangaId)
    }

    override suspend fun finish(mangaId: Long) {
        handler.await { series_countsQueries.finish(mangaId) }
    }
}
// AK <--
