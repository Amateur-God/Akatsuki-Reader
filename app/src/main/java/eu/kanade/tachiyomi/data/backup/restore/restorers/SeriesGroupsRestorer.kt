package eu.kanade.tachiyomi.data.backup.restore.restorers

import eu.kanade.tachiyomi.data.backup.models.BackupSeriesGroup
import eu.kanade.tachiyomi.data.cache.SeriesCoverCache
import mihon.app.di.globalAppGraph
import tachiyomi.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.series.repository.SeriesGroupRepository

class SeriesGroupsRestorer(
    private val getMangaByUrlAndSourceId: GetMangaByUrlAndSourceId = globalAppGraph.getMangaByUrlAndSourceId,
    private val seriesGroupRepository: SeriesGroupRepository = globalAppGraph.seriesGroupRepository,
    private val seriesCoverCache: SeriesCoverCache = globalAppGraph.seriesCoverCache,
) {
    suspend operator fun invoke(backupSeriesGroups: List<BackupSeriesGroup>) {
        if (backupSeriesGroups.isEmpty()) return

        for (backupGroup in backupSeriesGroups) {
            if (backupGroup.name.isBlank()) continue
            val resolvedMembers = backupGroup.members.mapNotNull { member ->
                val manga = getMangaByUrlAndSourceId.await(member.url, member.source)
                    ?: return@mapNotNull null
                manga.id to member.sortOrder
            }
            if (resolvedMembers.isEmpty()) continue

            val coverMangaId = if (backupGroup.coverMangaSource != null && !backupGroup.coverMangaUrl.isNullOrEmpty()) {
                getMangaByUrlAndSourceId.await(backupGroup.coverMangaUrl, backupGroup.coverMangaSource)?.id
            } else {
                null
            }

            val coverUrl = backupGroup.coverUrl?.trim()?.takeIf { it.isNotEmpty() }
            val result = seriesGroupRepository.restoreGroup(
                name = backupGroup.name,
                coverUpdatedAt = if (backupGroup.customCover != null || coverUrl != null) {
                    backupGroup.coverUpdatedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
                } else {
                    0L
                },
                coverMangaId = coverMangaId,
                coverUrl = coverUrl,
                members = resolvedMembers,
            )

            val coverBytes = backupGroup.customCover
            if (result.shouldWriteCustomCover && coverBytes != null && coverBytes.isNotEmpty()) {
                coverBytes.inputStream().use { input ->
                    seriesCoverCache.setCover(result.seriesId, input)
                }
            }
        }
    }
}
