package tachiyomi.domain.chapter.interactor

import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.chapter.repository.SeriesCounts
import tachiyomi.domain.chapter.repository.SeriesCountsRepository
import tachiyomi.domain.chapter.service.countVisibleChapters
import tachiyomi.domain.manga.repository.MangaMergeRepository

// AK -->
/**
 * Keeps the stored chapter counts (series_counts.sq) current. The library and history badges read those counts,
 * and they are made here with the same steps as the series' chapter list: the chapters with excluded scanlators left
 * out, a merged entry's dedupe, then [countVisibleChapters] for both settings of the smart merge switch.
 *
 * Database triggers queue a series whenever a write can change its counts, and new chapters are found by id
 * ([SeriesCountsRepository.markNewChapters]). [start] recounts the queue whenever the database changes, and [await]
 * recounts it before a caller that reads the counts once rather than following them.
 */
class RefreshSeriesCounts(
    private val seriesCountsRepository: SeriesCountsRepository,
    private val chapterRepository: ChapterRepository,
    private val mangaMergeRepository: MangaMergeRepository,
    private val getMergedChaptersByMangaId: GetMergedChaptersByMangaId,
) {

    /**
     * Recounts every queued series. With nothing to do it only reads: the reader's page turns wake [start] on every
     * page, and they must not cost a write.
     */
    suspend fun await() = mutex.withLock {
        val pending = seriesCountsRepository.pending()
        if (pending.rulesVersion != RULES_VERSION) {
            seriesCountsRepository.markAll(RULES_VERSION)
        } else if (!pending.newChapters && !pending.queued) {
            return@withLock
        }
        if (pending.newChapters) seriesCountsRepository.markNewChapters()
        while (true) {
            val claimed = seriesCountsRepository.getClaimed(BATCH).ifEmpty {
                if (seriesCountsRepository.claim(BATCH) == 0L) return@withLock
                seriesCountsRepository.getClaimed(BATCH)
            }
            val counted = claimed.mapNotNull { mangaId ->
                try {
                    // A series deleted since it was queued has nothing to count
                    count(mangaId).also { if (it == null) seriesCountsRepository.finish(mangaId) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Dropped rather than retried, so one series that cannot be read can't keep the others waiting.
                    // Its counts stay as they were until its next change queues it again.
                    logcat(LogPriority.ERROR, e) { "Could not count the chapters of series $mangaId" }
                    seriesCountsRepository.finish(mangaId)
                    null
                }
            }
            seriesCountsRepository.saveAll(counted)
        }
    }

    /**
     * Recounts whenever the database changes, for as long as [scope] lives. [SeriesCountsRepository.changes] never
     * emits for the recount's own writes, so this goes quiet once the queue is empty.
     */
    @OptIn(FlowPreview::class)
    fun start(scope: CoroutineScope, dispatcher: CoroutineDispatcher = Dispatchers.IO) {
        scope.launch(dispatcher) {
            seriesCountsRepository.changes()
                // A library update or a restore writes in bursts; one recount after each burst is enough
                .debounce(DEBOUNCE_MILLIS)
                .onEach { awaitQuietly() }
                // A failed read of changes() itself would end the watch for the rest of the process
                // Only exceptions are retried: an Error (out of memory) or a cancellation ends the watch
                .retryWhen { cause, _ ->
                    if (cause !is Exception || cause is CancellationException) return@retryWhen false
                    logcat(LogPriority.ERROR, cause) { "Chapter count watch failed, restarting" }
                    delay(RETRY_MILLIS)
                    true
                }
                .collect()
        }
    }

    /** [await], logging a failure instead of throwing it: stored counts that lag are better than no library. */
    suspend fun awaitQuietly() {
        try {
            await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Could not recount chapter counts" }
        }
    }

    /** The series' counts, or null when it no longer exists. */
    private suspend fun count(mangaId: Long): SeriesCounts? {
        val manga = seriesCountsRepository.getSeries(mangaId) ?: return null
        val isMerged = manga.source == MERGED_SOURCE_ID
        // Read from the repositories rather than through the list's interactors, which answer a failed read with an
        // empty list: that would be stored as zero chapters
        val chapters = if (isMerged) {
            chapterRepository.getMergedChapterByMangaId(mangaId, applyFilter = true)
        } else {
            chapterRepository.getChapterByMangaId(mangaId, applyFilter = true)
        }
        val listed = if (isMerged) {
            getMergedChaptersByMangaId.dedupe(mangaMergeRepository.getReferencesById(mangaId), chapters)
        } else {
            chapters
        }

        fun countWith(mergeEnabled: Boolean) = listed.countVisibleChapters(
            priority = manga.scanlatorPriority,
            blacklistedChapters = manga.blacklistedChapters,
            rangeRules = manga.scanlatorRangeRules,
            mergeEnabled = mergeEnabled,
        )
        return SeriesCounts(
            mangaId = mangaId,
            merged = countWith(mergeEnabled = true),
            uploads = countWith(mergeEnabled = false),
            latestUpload = chapters.maxOfOrNull { it.dateUpload } ?: 0L,
            fetchedAt = chapters.maxOfOrNull { it.dateFetch } ?: 0L,
            lastRead = seriesCountsRepository.getLastRead(mangaId, isMerged),
        )
    }

    companion object {
        /**
         * The version of the counting rules. Raise it whenever a change to the chapter list's rules can change a count,
         * and every series is recounted on the next start.
         */
        const val RULES_VERSION = 1L

        private const val BATCH = 50L
        private const val DEBOUNCE_MILLIS = 300L
        private const val RETRY_MILLIS = 5_000L

        /** One recount at a time in the process: the claims assume a single worker. */
        private val mutex = Mutex()
    }
}
// AK <--
