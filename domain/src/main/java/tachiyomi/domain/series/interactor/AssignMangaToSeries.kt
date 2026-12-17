package tachiyomi.domain.series.interactor

import dev.zacsweers.metro.Inject
import tachiyomi.domain.series.repository.SeriesGroupRepository

@Inject
class AssignMangaToSeries(
    private val seriesGroupRepository: SeriesGroupRepository,
) {
    suspend fun await(name: String, mangaIds: List<Long>): Result {
        val trimmed = name.trim()
        val distinctIds = mangaIds.distinct()
        if (trimmed.isBlank() || distinctIds.isEmpty()) return Result.InvalidInput
        val assigned = seriesGroupRepository.assignToSeries(trimmed, distinctIds)
        return Result.Success(
            seriesId = assigned.seriesId,
            deletedEmptyGroupIds = assigned.deletedEmptyGroupIds,
        )
    }

    sealed interface Result {
        data class Success(
            val seriesId: Long,
            val deletedEmptyGroupIds: List<Long>,
        ) : Result

        data object InvalidInput : Result
    }
}
