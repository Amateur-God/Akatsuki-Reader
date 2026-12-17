package tachiyomi.domain.series.interactor

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import tachiyomi.domain.series.model.SeriesGroupWithMembers
import tachiyomi.domain.series.repository.SeriesGroupRepository

@Inject
class GetSeriesGroups(
    private val seriesGroupRepository: SeriesGroupRepository,
) {
    fun subscribe(): Flow<List<SeriesGroupWithMembers>> = seriesGroupRepository.getAllAsFlow()

    suspend fun await(): List<SeriesGroupWithMembers> = seriesGroupRepository.getAll()

    suspend fun awaitById(id: Long): SeriesGroupWithMembers? = seriesGroupRepository.getById(id)
}
