package tachiyomi.domain.importer.interactor

import dev.zacsweers.metro.Inject
import tachiyomi.domain.importer.repository.ImportSessionRepository

@Inject
class SetImportEntryCover(
    private val repository: ImportSessionRepository,
) {
    suspend fun await(sessionId: String, entryId: String, coverUrl: String) =
        repository.setEntryCover(sessionId, entryId, coverUrl)
}
