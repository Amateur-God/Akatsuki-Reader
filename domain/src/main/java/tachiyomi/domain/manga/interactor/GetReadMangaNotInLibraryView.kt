package tachiyomi.domain.manga.interactor

import tachiyomi.domain.chapter.interactor.RefreshSeriesCounts
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.repository.MangaRepository

class GetReadMangaNotInLibraryView(
    private val mangaRepository: MangaRepository,
    // AK -->
    private val refreshSeriesCounts: RefreshSeriesCounts,
    // AK <--
) {

    suspend fun await(): List<LibraryManga> {
        // AK --> a one-off read gets counts with every queued series recounted
        refreshSeriesCounts.awaitQuietly()
        // AK <--
        return mangaRepository.getReadMangaNotInLibraryView()
    }
}
