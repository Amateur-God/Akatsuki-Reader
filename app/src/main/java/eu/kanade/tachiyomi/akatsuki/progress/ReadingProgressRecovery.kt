package eu.kanade.tachiyomi.akatsuki.progress

import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import mihon.domain.source.interactor.UpdateMangaFromRemote
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.chapter.service.hundredths
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.history.interactor.UpsertHistory
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.manga.interactor.GetFavorites
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// AK -->
/**
 * Brings back progress a migration did not carry over. Migrating an entry leaves the old copy in the database, out of
 * the library but with its read chapters, so what was lost is still there. Copies are matched by title, which can be
 * wrong, so [find] only lists them and the user picks which to [recover].
 */
class ReadingProgressRecovery(
    private val getFavorites: GetFavorites = Injekt.get(),
    private val mangaRepository: MangaRepository = Injekt.get(),
    private val getChapters: GetChaptersByMangaId = Injekt.get(),
    private val chapterRepository: ChapterRepository = Injekt.get(),
    private val getHistory: GetHistory = Injekt.get(),
    private val upsertHistory: UpsertHistory = Injekt.get(),
    private val updateMangaFromRemote: UpdateMangaFromRemote = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
) {

    data class Candidate(
        val manga: Manga,
        val oldCopies: List<Manga>,
        /** Where the copy that was read furthest is from. */
        val oldSource: String,
        val oldReadTo: Double,
        val readTo: Double?,
        /** Null when the library entry has no chapters yet: they are loaded first. */
        val chapterCount: Int?,
    )

    enum class Outcome { RECOVERED, CHAPTERS_NOT_LOADED, NOTHING_TO_MARK, FAILED }

    /** Library entries with an older copy, outside the library, that has chapters read which they do not. */
    suspend fun find(): List<Candidate> {
        val oldCopies = mangaRepository.getReadMangaNotInLibrary()
            .filter { it.source != MERGED_SOURCE_ID && it.titleKey().isNotEmpty() }
            .groupBy { it.titleKey() }
        return getFavorites.await()
            // A merged entry's chapters belong to the entries it merges
            .filter { it.source != MERGED_SOURCE_ID }
            .mapNotNull { manga -> oldCopies[manga.titleKey()]?.let { candidate(manga, it) } }
            .sortedBy { it.manga.title.lowercase() }
    }

    private suspend fun candidate(manga: Manga, oldCopies: List<Manga>): Candidate? {
        val oldChapters = oldCopies.associateWith { getChapters.await(it.id) }
        val (oldCopy, oldReadTo) = oldChapters
            .mapNotNull { (copy, chapters) -> ReadingProgress.readTo(chapters)?.let { copy to it } }
            .maxByOrNull { (_, readTo) -> readTo }
            ?: return null
        val chapters = getChapters.await(manga.id)
        val toMark = ReadingProgress.chaptersToMarkRead(chapters, oldChapters.values.flatten())
        if (chapters.isNotEmpty() && toMark.isEmpty()) return null
        return Candidate(
            manga = manga,
            oldCopies = oldCopies,
            oldSource = sourceManager.getOrStub(oldCopy.source).name.ifBlank { oldCopy.source.toString() },
            oldReadTo = oldReadTo,
            readTo = ReadingProgress.readTo(chapters),
            chapterCount = toMark.size.takeIf { chapters.isNotEmpty() },
        )
    }

    /** Marks the chapters read in the older copies as read in the library entry, with their bookmarks and history. */
    suspend fun recover(candidate: Candidate): Outcome = try {
        val manga = candidate.manga
        val loaded = getChapters.await(manga.id).isNotEmpty() ||
            updateMangaFromRemote(manga = manga, fetchChapters = true).isSuccess
        if (loaded) markRead(manga, candidate.oldCopies) else Outcome.CHAPTERS_NOT_LOADED
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Could not recover reading progress" }
        Outcome.FAILED
    }

    private suspend fun markRead(manga: Manga, oldCopies: List<Manga>): Outcome {
        val oldChapters = oldCopies.flatMap { getChapters.await(it.id) }
        val toMark = ReadingProgress.chaptersToMarkRead(getChapters.await(manga.id), oldChapters)
        if (toMark.isEmpty()) return Outcome.NOTHING_TO_MARK

        val bookmarked = oldChapters.filter { it.bookmark }.mapTo(HashSet()) { it.hundredths() }
        chapterRepository.updateAll(
            toMark.map {
                ChapterUpdate(id = it.id, read = true, bookmark = it.bookmark || it.hundredths() in bookmarked)
            },
        )

        val hasHistory = getHistory.await(manga.id).mapTo(HashSet()) { it.chapterId }
        val oldHistory = oldCopies.flatMap { getHistory.await(it.id) }.associateBy { it.chapterId }
        val historyByNumber = oldChapters
            .mapNotNull { chapter -> oldHistory[chapter.id]?.let { chapter.hundredths() to it } }
            .groupBy({ it.first }, { it.second })
        upsertHistory.awaitAll(
            toMark
                // One per chapter number, so reading time is not counted once per scanlator
                .distinctBy { it.hundredths() }
                .filter { it.id !in hasHistory }
                .mapNotNull { chapter ->
                    val latest = historyByNumber[chapter.hundredths()]
                        ?.filter { it.readAt != null }
                        ?.maxByOrNull { it.readAt!! }
                        ?: return@mapNotNull null
                    HistoryUpdate(chapter.id, latest.readAt!!, latest.readDuration)
                },
        )
        return Outcome.RECOVERED
    }

    private fun Manga.titleKey() = ogTitle.trim().lowercase()
}
// AK <--
