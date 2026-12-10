package eu.kanade.tachiyomi.data.backup.create.creators

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.source.Source
import mihon.app.di.globalAppGraph
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager

class SourcesBackupCreator(
    private val sourceManager: SourceManager = globalAppGraph.sourceManager,
) {

    operator fun invoke(mangas: List<BackupManga>): List<BackupSource> {
        return sourcesOf(mangas.asSequence().map(BackupManga::source))
    }

    /**
     * The same list from the library entries themselves, for a backup that writes its entries as
     * they are produced and so never holds the finished [BackupManga]s to read it back from.
     */
    fun fromLibrary(mangas: List<Manga>): List<BackupSource> {
        return sourcesOf(mangas.asSequence().map(Manga::source))
    }

    private fun sourcesOf(sourceIds: Sequence<Long>): List<BackupSource> {
        return sourceIds
            .distinct()
            .map(sourceManager::getOrStub)
            .map { it.toBackupSource() }
            .toList()
    }
}

private fun Source.toBackupSource() =
    BackupSource(
        name = this.name,
        sourceId = this.id,
    )
