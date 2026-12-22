package tachiyomi.domain.manga.interactor

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository

// AK -->
/**
 * Changes a series' scanlator settings (priority, chapter blacklist, range rules) from their current stored value.
 *
 * Every change is computed from the manga as stored and written under one lock shared by all instances, so two quick
 * changes from the details screen and the scanlator settings screen can't both start from the same old value and
 * have the later write undo the earlier one. [change] returns null to write nothing.
 */
class UpdateScanlatorSettings(
    private val mangaRepository: MangaRepository,
) {

    suspend fun await(mangaId: Long, change: (Manga) -> MangaUpdate?): Boolean = mutex.withLock {
        val update = change(mangaRepository.getMangaById(mangaId)) ?: return@withLock false
        mangaRepository.update(update)
    }

    private companion object {
        val mutex = Mutex()
    }
}
// AK <--
