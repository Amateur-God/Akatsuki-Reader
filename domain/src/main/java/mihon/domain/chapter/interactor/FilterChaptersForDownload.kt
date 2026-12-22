package mihon.domain.chapter.interactor

import exh.source.MERGED_SOURCE_ID
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.GetMergedChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.applyScanlatorVisibility
import tachiyomi.domain.chapter.service.isChapterBlacklisted
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga

/**
 * Interactor responsible for determining which chapters of a manga should be downloaded.
 *
 * @property getChaptersByMangaId Interactor for retrieving chapters by manga ID.
 * @property downloadPreferences User preferences related to chapter downloads.
 * @property getCategories Interactor for retrieving categories associated with a manga.
 */
class FilterChaptersForDownload(
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val getMergedChaptersByMangaId: GetMergedChaptersByMangaId,
    private val downloadPreferences: DownloadPreferences,
    private val getCategories: GetCategories,
    // AK -->
    private val libraryPreferences: LibraryPreferences,
    // AK <--
) {

    /**
     * Determines which chapters of a manga should be downloaded based on user preferences.
     * This should check if user preferences & manga's categories allowed to download
     *
     * @param manga The manga for which chapters may be downloaded.
     * @param newChapters The list of new chapters available for the manga.
     * @return A list of chapters that should be downloaded
     */
    suspend fun await(manga: Manga, newChapters: List<Chapter>): List<Chapter> {
        if (
            newChapters.isEmpty() ||
            !downloadPreferences.downloadNewChapters().get() ||
            !manga.shouldDownloadNewChapters()
        ) {
            return emptyList()
        }

        // SY -->
        val existingChapters = if (manga.source == MERGED_SOURCE_ID) {
            getMergedChaptersByMangaId.await(manga.id, /* KMK --> */ applyFilter = true /* KMK <-- */)
        } else {
            getChaptersByMangaId.await(manga.id, /* KMK --> */ applyFilter = true /* KMK <-- */)
        }
        // SY <--

        // AK --> Only chapters the chapter list shows are downloaded, whatever the download preferences say: not a
        // blacklisted chapter, and with the smart merge on not another scanlator's copy of a number the merge shows
        // from someone else. The merge is judged on the whole series, as the list judges it. Checked before the
        // unread-only branch, which returns the list it is given.
        val mergeEnabled = libraryPreferences.smartScanlatorMerge().get()
        val visibleIds = if (mergeEnabled) {
            existingChapters
                .applyScanlatorVisibility(
                    priority = manga.scanlatorPriority,
                    blacklistedChapters = manga.blacklistedChapters,
                    rangeRules = manga.scanlatorRangeRules,
                    mergeEnabled = true,
                )
                .mapTo(HashSet()) { it.id }
        } else {
            null
        }
        val allowed = newChapters.filter {
            !isChapterBlacklisted(it, manga.blacklistedChapters) && (visibleIds == null || it.id in visibleIds)
        }
        if (allowed.isEmpty()) return emptyList()

        if (!downloadPreferences.downloadNewUnreadChaptersOnly().get()) return allowed
        // AK <--

        val readChapterNumbers = existingChapters
            .asSequence()
            .filter { it.read && it.isRecognizedNumber }
            .map { it.chapterNumber }
            .toSet()

        return /* AK --> */ allowed /* AK <-- */.filterNot { it.chapterNumber in readChapterNumbers }
    }

    /**
     * Determines whether new chapters should be downloaded for the manga based on user preferences and the
     * categories to which the manga belongs.
     *
     * @return `true` if chapters of the manga should be downloaded
     */
    private suspend fun Manga.shouldDownloadNewChapters(): Boolean {
        if (!favorite) return false

        val categories = getCategories.await(id).map { it.id }.ifEmpty { listOf(DEFAULT_CATEGORY_ID) }
        val includedCategories = downloadPreferences.downloadNewChapterCategories().get().map { it.toLong() }
        val excludedCategories = downloadPreferences.downloadNewChapterCategoriesExclude().get().map { it.toLong() }

        return when {
            // Default Download from all categories
            includedCategories.isEmpty() && excludedCategories.isEmpty() -> true
            // In excluded category
            categories.any { it in excludedCategories } -> false
            // Included category not selected
            includedCategories.isEmpty() -> true
            // In included category
            else -> categories.any { it in includedCategories }
        }
    }

    companion object {
        private const val DEFAULT_CATEGORY_ID = 0L
    }
}
