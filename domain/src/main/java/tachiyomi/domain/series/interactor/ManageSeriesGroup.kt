package tachiyomi.domain.series.interactor

import dev.zacsweers.metro.Inject
import tachiyomi.domain.series.repository.SeriesGroupRepository

@Inject
class ManageSeriesGroup(
    private val seriesGroupRepository: SeriesGroupRepository,
) {
    suspend fun setMembers(seriesId: Long, mangaIds: List<Long>): List<Long> {
        return seriesGroupRepository.setMembers(seriesId, mangaIds.distinct())
    }

    suspend fun removeMembers(mangaIds: List<Long>): List<Long> {
        val distinctIds = mangaIds.distinct()
        if (distinctIds.isEmpty()) return emptyList()
        return seriesGroupRepository.removeMembers(distinctIds)
    }

    suspend fun reorderMembers(seriesId: Long, orderedMangaIds: List<Long>) {
        val distinctIds = orderedMangaIds.distinct()
        if (distinctIds.isEmpty()) return
        seriesGroupRepository.reorderMembers(seriesId, distinctIds)
    }

    suspend fun rename(seriesId: Long, newName: String): SeriesGroupRepository.RenameResult {
        return seriesGroupRepository.rename(seriesId, newName)
    }

    suspend fun setCover(
        seriesId: Long,
        coverUpdatedAt: Long,
        coverMangaId: Long?,
        coverUrl: String? = null,
    ) {
        seriesGroupRepository.setCover(seriesId, coverUpdatedAt, coverMangaId, coverUrl)
    }

    suspend fun deleteGroup(seriesId: Long) {
        seriesGroupRepository.deleteGroup(seriesId)
    }
}
