package tachiyomi.domain.chapter.interactor

import exh.source.MERGED_SOURCE_ID
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.chapter.repository.SeriesCounts
import tachiyomi.domain.chapter.repository.SeriesCountsPending
import tachiyomi.domain.chapter.repository.SeriesCountsRepository
import tachiyomi.domain.chapter.service.ChapterCounts
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MergedMangaReference
import tachiyomi.domain.manga.repository.MangaMergeRepository

// AK -->
class RefreshSeriesCountsTest {

    private val chapterRepository = mockk<ChapterRepository>()
    private val mangaMergeRepository = mockk<MangaMergeRepository>()

    /**
     * A queue holding [queued] once, with every write recorded. Like the real repository, its own writes never make
     * [changes] emit: only [externalChanges] does, standing for the app's writes to chapters, history and series.
     */
    private class FakeSeriesCounts(
        private val series: Map<Long, Manga>,
        queued: List<Long>,
        private val lastRead: Long = 0L,
        var rulesVersion: Long = RefreshSeriesCounts.RULES_VERSION,
    ) : SeriesCountsRepository {
        private val unclaimed = queued.toMutableList()
        private val claimed = mutableListOf<Long>()
        val saved = mutableListOf<SeriesCounts>()
        val finished = mutableListOf<Long>()
        var markedAll = false
        var writes = 0
        var pendingReads = 0
        val externalChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 16)

        override fun changes() = externalChanges
        override suspend fun pending(): SeriesCountsPending {
            pendingReads++
            return SeriesCountsPending(rulesVersion, newChapters = false, queued = unclaimed.isNotEmpty() || claimed.isNotEmpty())
        }
        override suspend fun markAll(rulesVersion: Long) {
            writes++
            markedAll = true
            this.rulesVersion = rulesVersion
        }
        override suspend fun markNewChapters() {
            writes++
        }
        override suspend fun getClaimed(limit: Long) = claimed.take(limit.toInt())
        override suspend fun claim(limit: Long): Long {
            writes++
            val batch = unclaimed.take(limit.toInt())
            unclaimed.removeAll(batch)
            claimed.addAll(batch)
            return batch.size.toLong()
        }
        override suspend fun getSeries(mangaId: Long) = series[mangaId]
        override suspend fun getLastRead(mangaId: Long, merged: Boolean) = lastRead
        override suspend fun saveAll(counts: List<SeriesCounts>) {
            writes++
            saved += counts
            claimed.removeAll(counts.map { it.mangaId })
        }
        override suspend fun finish(mangaId: Long) {
            writes++
            finished += mangaId
            claimed.remove(mangaId)
        }
    }

    private fun refresh(repository: SeriesCountsRepository) = RefreshSeriesCounts(
        repository,
        chapterRepository,
        mangaMergeRepository,
        GetMergedChaptersByMangaId(chapterRepository, mockk()),
    )

    private fun chapter(id: Long, mangaId: Long, number: Double, scanlator: String?, read: Boolean = false) =
        Chapter.create().copy(
            id = id,
            mangaId = mangaId,
            chapterNumber = number,
            scanlator = scanlator,
            read = read,
            url = "/c$id",
            dateUpload = id * 10,
            dateFetch = id * 100,
        )

    private fun reference(mangaId: Long?, sortMode: Int, sourceId: Long) = MergedMangaReference(
        id = mangaId ?: 0L,
        isInfoManga = false,
        getChapterUpdates = true,
        chapterSortMode = sortMode,
        chapterPriority = 0,
        downloadChapters = false,
        mergeId = 100L,
        mergeUrl = "/merged",
        mangaId = mangaId,
        mangaUrl = "/m$mangaId",
        mangaSourceId = sourceId,
    )

    @Test
    fun `a series is counted with the merge on and off, with its dates`() = runTest {
        val manga = Manga.create().copy(id = 1L)
        coEvery { chapterRepository.getChapterByMangaId(1L, true) } returns listOf(
            chapter(1, 1, 1.0, "A", read = true),
            chapter(2, 1, 1.0, "B"),
            chapter(3, 1, 2.0, "A"),
        )
        val repository = FakeSeriesCounts(mapOf(1L to manga), listOf(1L), lastRead = 7L)

        refresh(repository).await()

        repository.saved shouldBe listOf(
            SeriesCounts(
                mangaId = 1L,
                merged = ChapterCounts(total = 2, read = 1, bookmarked = 0, bookmarkedRead = 0),
                uploads = ChapterCounts(total = 3, read = 1, bookmarked = 0, bookmarkedRead = 0),
                latestUpload = 30L,
                fetchedAt = 300L,
                lastRead = 7L,
            ),
        )
    }

    @Test
    fun `a merged entry counts the chapters its dedupe mode lists`() = runTest {
        val entry = Manga.create().copy(id = 100L, source = MERGED_SOURCE_ID)
        // Member 1 has chapters 1-100 and member 2 chapters 101-110. With the most chapters mode, the list shows
        // member 1's 100 only.
        val chapters = (1L..100L).map { chapter(it, 1L, it.toDouble(), null) } +
            (101L..110L).map { chapter(it, 2L, it.toDouble(), null) }
        coEvery { chapterRepository.getMergedChapterByMangaId(100L, true) } returns chapters
        coEvery { mangaMergeRepository.getReferencesById(100L) } returns listOf(
            reference(100L, MergedMangaReference.CHAPTER_SORT_MOST_CHAPTERS, MERGED_SOURCE_ID),
            reference(1L, MergedMangaReference.CHAPTER_SORT_MOST_CHAPTERS, 1L),
            reference(2L, MergedMangaReference.CHAPTER_SORT_MOST_CHAPTERS, 2L),
        )
        val repository = FakeSeriesCounts(mapOf(100L to entry), listOf(100L))

        refresh(repository).await()

        repository.saved.single().merged.total shouldBe 100L
        repository.saved.single().uploads.total shouldBe 100L
        // The dates come from every member's chapters, as stock Komikku has them
        repository.saved.single().latestUpload shouldBe 1100L
    }

    @Test
    fun `a series that no longer exists is dropped from the queue`() = runTest {
        val repository = FakeSeriesCounts(emptyMap(), listOf(5L))

        refresh(repository).await()

        repository.saved shouldBe emptyList()
        repository.finished shouldBe listOf(5L)
    }

    @Test
    fun `a series that cannot be read does not hold up the others`() = runTest {
        val broken = Manga.create().copy(id = 1L)
        val fine = Manga.create().copy(id = 2L)
        coEvery { chapterRepository.getChapterByMangaId(1L, true) } throws IllegalStateException("disk")
        coEvery { chapterRepository.getChapterByMangaId(2L, true) } returns listOf(chapter(1, 2, 1.0, "A"))
        val repository = FakeSeriesCounts(mapOf(1L to broken, 2L to fine), listOf(1L, 2L))

        refresh(repository).await()

        repository.finished shouldBe listOf(1L)
        repository.saved.map { it.mangaId } shouldBe listOf(2L)
    }

    @Test
    fun `with nothing to do a recount writes nothing`() = runTest {
        val repository = FakeSeriesCounts(emptyMap(), emptyList())

        refresh(repository).await()

        repository.pendingReads shouldBe 1
        repository.writes shouldBe 0
    }

    @Test
    fun `the watch recounts once per change and then stays quiet`() = runTest {
        val manga = Manga.create().copy(id = 1L)
        coEvery { chapterRepository.getChapterByMangaId(1L, true) } returns listOf(chapter(1, 1, 1.0, "A"))
        val repository = FakeSeriesCounts(mapOf(1L to manga), listOf(1L))
        refresh(repository).start(backgroundScope, StandardTestDispatcher(testScheduler))
        runCurrent()

        repository.externalChanges.emit(Unit)
        advanceTimeBy(1_000)
        runCurrent()
        repository.saved.map { it.mangaId } shouldBe listOf(1L)
        val readsAfterOneChange = repository.pendingReads

        // No change from outside: the recount's own writes must not wake it again
        advanceTimeBy(60_000)
        runCurrent()
        repository.pendingReads shouldBe readsAfterOneChange
        readsAfterOneChange shouldBe 1

        // A page turn: one read, no write
        val writesBefore = repository.writes
        repository.externalChanges.emit(Unit)
        advanceTimeBy(1_000)
        runCurrent()
        repository.pendingReads shouldBe 2
        repository.writes shouldBe writesBefore
    }

    @Test
    fun `stored counts made with older rules are all recounted`() = runTest {
        val repository = FakeSeriesCounts(emptyMap(), emptyList(), rulesVersion = 0L)

        refresh(repository).await()

        repository.markedAll shouldBe true
        repository.rulesVersion shouldBe RefreshSeriesCounts.RULES_VERSION
    }
}
// AK <--
