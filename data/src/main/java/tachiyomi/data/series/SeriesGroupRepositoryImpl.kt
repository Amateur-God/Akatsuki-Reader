package tachiyomi.data.series

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import tachiyomi.data.Database
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.series.model.SeriesGroupWithMembers
import tachiyomi.domain.series.repository.SeriesGroupRepository

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SeriesGroupRepositoryImpl(
    private val handler: DatabaseHandler,
) : SeriesGroupRepository {

    override fun getAllAsFlow(): Flow<List<SeriesGroupWithMembers>> {
        return combine(
            handler.subscribeToList {
                series_groupQueries.getAllSeriesGroups(SeriesGroupMapper::mapSeriesGroup)
            },
            handler.subscribeToList {
                series_groupQueries.getAllMembers(SeriesGroupMapper::mapSeriesGroupMember)
            },
        ) { groups, members ->
            val membersBySeries = members.groupBy { it.seriesId }
            groups.map { group ->
                SeriesGroupWithMembers(
                    group = group,
                    members = membersBySeries[group.id].orEmpty(),
                )
            }
        }
    }

    override suspend fun getAll(): List<SeriesGroupWithMembers> {
        val groups = handler.awaitList {
            series_groupQueries.getAllSeriesGroups(SeriesGroupMapper::mapSeriesGroup)
        }
        val members = handler.awaitList {
            series_groupQueries.getAllMembers(SeriesGroupMapper::mapSeriesGroupMember)
        }
        val membersBySeries = members.groupBy { it.seriesId }
        return groups.map { group ->
            SeriesGroupWithMembers(
                group = group,
                members = membersBySeries[group.id].orEmpty(),
            )
        }
    }

    override suspend fun getById(id: Long): SeriesGroupWithMembers? {
        val group = handler.awaitOneOrNull {
            series_groupQueries.getSeriesGroupById(id, SeriesGroupMapper::mapSeriesGroup)
        } ?: return null
        val members = handler.awaitList {
            series_groupQueries.getMembersBySeriesId(id, SeriesGroupMapper::mapSeriesGroupMember)
        }
        return SeriesGroupWithMembers(group = group, members = members)
    }

    override suspend fun assignToSeries(name: String, mangaIds: List<Long>): SeriesGroupRepository.AssignResult {
        val trimmed = name.trim()
        return handler.await(inTransaction = true) {
            val existingGroup = series_groupQueries
                .getSeriesGroupByName(trimmed, SeriesGroupMapper::mapSeriesGroup)
                .executeAsOneOrNull()
            val targetSeriesId = if (existingGroup != null) {
                existingGroup.id
            } else {
                series_groupQueries.insertGroup(
                    name = trimmed,
                    coverUpdatedAt = 0L,
                    coverMangaId = null,
                    coverUrl = null,
                )
                series_groupQueries.selectLastInsertedRowId().executeAsOne()
            }

            val existingMembers = series_groupQueries
                .getMembersBySeriesId(targetSeriesId, SeriesGroupMapper::mapSeriesGroupMember)
                .executeAsList()
            val existingOrderByManga = existingMembers.associate { it.mangaId to it.sortOrder }
            var nextOrder = (existingMembers.maxOfOrNull { it.sortOrder } ?: -1) + 1

            for (mangaId in mangaIds) {
                val order = existingOrderByManga[mangaId] ?: nextOrder++
                series_groupQueries.upsertMember(
                    seriesId = targetSeriesId,
                    mangaId = mangaId,
                    sortOrder = order.toLong(),
                )
            }

            val deletedIds = cleanupEmptyGroups()
            SeriesGroupRepository.AssignResult(
                seriesId = targetSeriesId,
                deletedEmptyGroupIds = deletedIds,
            )
        }
    }

    override suspend fun setMembers(seriesId: Long, mangaIds: List<Long>): List<Long> {
        return handler.await(inTransaction = true) {
            if (mangaIds.isEmpty()) {
                series_groupQueries.removeAllMembersOfSeries(seriesId)
                return@await cleanupEmptyGroups()
            }

            val existingOrderByManga = series_groupQueries
                .getMembersBySeriesId(seriesId, SeriesGroupMapper::mapSeriesGroupMember)
                .executeAsList()
                .associate { it.mangaId to it.sortOrder }
            var nextOrder = (existingOrderByManga.values.maxOrNull() ?: -1) + 1

            series_groupQueries.removeMembersOfSeriesNotIn(seriesId, mangaIds)
            for (mangaId in mangaIds) {
                val order = existingOrderByManga[mangaId] ?: nextOrder++
                series_groupQueries.upsertMember(
                    seriesId = seriesId,
                    mangaId = mangaId,
                    sortOrder = order.toLong(),
                )
            }

            cleanupEmptyGroups()
        }
    }

    override suspend fun removeMembers(mangaIds: List<Long>): List<Long> {
        if (mangaIds.isEmpty()) return emptyList()
        return handler.await(inTransaction = true) {
            series_groupQueries.removeMembersByMangaIds(mangaIds)
            cleanupEmptyGroups()
        }
    }

    override suspend fun reorderMembers(seriesId: Long, orderedMangaIds: List<Long>) {
        handler.await(inTransaction = true) {
            orderedMangaIds.forEachIndexed { index, mangaId ->
                series_groupQueries.updateMemberOrder(
                    sortOrder = index.toLong(),
                    seriesId = seriesId,
                    mangaId = mangaId,
                )
            }
        }
    }

    override suspend fun rename(seriesId: Long, newName: String): SeriesGroupRepository.RenameResult {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return SeriesGroupRepository.RenameResult.BlankName
        return handler.await(inTransaction = true) {
            series_groupQueries
                .getSeriesGroupById(seriesId, SeriesGroupMapper::mapSeriesGroup)
                .executeAsOneOrNull()
                ?: return@await SeriesGroupRepository.RenameResult.NotFound

            val conflict = series_groupQueries
                .getSeriesGroupByName(trimmed, SeriesGroupMapper::mapSeriesGroup)
                .executeAsOneOrNull()
            if (conflict != null && conflict.id != seriesId) {
                return@await SeriesGroupRepository.RenameResult.DuplicateName
            }

            series_groupQueries.renameGroup(name = trimmed, id = seriesId)
            SeriesGroupRepository.RenameResult.Success
        }
    }

    override suspend fun setCover(
        seriesId: Long,
        coverUpdatedAt: Long,
        coverMangaId: Long?,
        coverUrl: String?,
    ) {
        handler.await {
            series_groupQueries.updateGroupCover(
                coverUpdatedAt = coverUpdatedAt,
                coverMangaId = coverMangaId,
                coverUrl = coverUrl,
                id = seriesId,
            )
        }
    }

    override suspend fun deleteGroup(seriesId: Long) {
        handler.await(inTransaction = true) {
            series_groupQueries.deleteGroup(seriesId)
        }
    }

    override suspend fun restoreGroup(
        name: String,
        coverUpdatedAt: Long,
        coverMangaId: Long?,
        coverUrl: String?,
        members: List<Pair<Long, Int>>,
    ): SeriesGroupRepository.RestoreResult {
        val trimmed = name.trim()
        val normalizedUrl = coverUrl?.trim()?.takeIf { it.isNotEmpty() }
        return handler.await(inTransaction = true) {
            val existing = series_groupQueries
                .getSeriesGroupByName(trimmed, SeriesGroupMapper::mapSeriesGroup)
                .executeAsOneOrNull()

            val shouldWriteCover: Boolean
            val targetId: Long
            if (existing == null) {
                series_groupQueries.insertGroup(
                    name = trimmed,
                    coverUpdatedAt = coverUpdatedAt,
                    coverMangaId = coverMangaId,
                    coverUrl = normalizedUrl,
                )
                targetId = series_groupQueries.selectLastInsertedRowId().executeAsOne()
                shouldWriteCover = coverUpdatedAt > 0L
            } else {
                targetId = existing.id
                shouldWriteCover = coverUpdatedAt > existing.coverUpdatedAt
                val resolvedUpdatedAt = if (shouldWriteCover) coverUpdatedAt else existing.coverUpdatedAt
                val hasNoExistingCover = existing.coverUpdatedAt == 0L &&
                    existing.coverMangaId == null &&
                    existing.coverUrl.isNullOrBlank()
                val resolvedCoverMangaId = when {
                    shouldWriteCover -> coverMangaId
                    hasNoExistingCover -> coverMangaId
                    else -> existing.coverMangaId
                }
                val resolvedCoverUrl = when {
                    shouldWriteCover -> normalizedUrl
                    hasNoExistingCover -> normalizedUrl
                    else -> existing.coverUrl
                }
                series_groupQueries.updateGroupCover(
                    coverUpdatedAt = resolvedUpdatedAt,
                    coverMangaId = resolvedCoverMangaId,
                    coverUrl = resolvedCoverUrl,
                    id = targetId,
                )
            }

            val existingMembers = series_groupQueries
                .getMembersBySeriesId(targetId, SeriesGroupMapper::mapSeriesGroupMember)
                .executeAsList()
            val existingOrders = existingMembers.associate { it.mangaId to it.sortOrder }
            var nextOrder = (existingOrders.values.maxOrNull() ?: -1) + 1

            for ((mangaId, sortOrder) in members.sortedBy { it.second }) {
                val order = existingOrders[mangaId] ?: if (existing == null) sortOrder else nextOrder++
                series_groupQueries.upsertMember(
                    seriesId = targetId,
                    mangaId = mangaId,
                    sortOrder = order.toLong(),
                )
            }

            cleanupEmptyGroups()
            SeriesGroupRepository.RestoreResult(
                seriesId = targetId,
                shouldWriteCustomCover = shouldWriteCover,
            )
        }
    }

    private fun Database.cleanupEmptyGroups(): List<Long> {
        series_groupQueries.clearMissingCoverManga()
        val emptyIds = series_groupQueries.getEmptyGroupIds().executeAsList()
        if (emptyIds.isNotEmpty()) {
            series_groupQueries.deleteEmptyGroups()
        }
        return emptyIds
    }
}
