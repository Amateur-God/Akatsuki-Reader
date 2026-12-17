package eu.kanade.tachiyomi.data.backup.create.creators

import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.models.BackupSeriesGroup
import eu.kanade.tachiyomi.data.backup.models.BackupSeriesMember
import eu.kanade.tachiyomi.data.cache.SeriesCoverCache
import mihon.app.di.globalAppGraph
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.series.interactor.GetSeriesGroups

class SeriesGroupsBackupCreator(
    private val getSeriesGroups: GetSeriesGroups = globalAppGraph.getSeriesGroups,
    private val seriesCoverCache: SeriesCoverCache = globalAppGraph.seriesCoverCache,
) {
    suspend operator fun invoke(
        backedUpManga: List<Manga>,
        options: BackupOptions,
    ): List<BackupSeriesGroup> {
        val mangaById = backedUpManga.associateBy { it.id }
        val seriesGroups = getSeriesGroups.await()
        return seriesGroups.mapNotNull { entry ->
            val group = entry.group
            val members = entry.members.mapNotNull { member ->
                val manga = mangaById[member.mangaId] ?: return@mapNotNull null
                BackupSeriesMember(
                    source = manga.source,
                    url = manga.url,
                    sortOrder = member.sortOrder,
                )
            }
            if (members.isEmpty()) return@mapNotNull null

            val coverManga = group.coverMangaId?.let { mangaById[it] }
            val customCoverBytes = if (options.customCovers) {
                seriesCoverCache.getCoverFile(group.id)?.let { coverFile ->
                    readCustomCoverForBackup(coverFile, group.id)
                }
            } else {
                null
            }

            val coverUrl = group.coverUrl?.takeIf { it.isNotBlank() }
            BackupSeriesGroup(
                name = group.name,
                coverUpdatedAt = if (customCoverBytes != null || coverUrl != null) group.coverUpdatedAt else 0L,
                customCover = customCoverBytes,
                coverMangaSource = coverManga?.source,
                coverMangaUrl = coverManga?.url,
                members = members,
                coverUrl = coverUrl,
            )
        }
    }
}
