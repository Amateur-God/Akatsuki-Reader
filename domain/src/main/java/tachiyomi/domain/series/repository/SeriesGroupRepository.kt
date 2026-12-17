package tachiyomi.domain.series.repository

import kotlinx.coroutines.flow.Flow
import tachiyomi.domain.series.model.SeriesGroupWithMembers

interface SeriesGroupRepository {
    fun getAllAsFlow(): Flow<List<SeriesGroupWithMembers>>

    suspend fun getAll(): List<SeriesGroupWithMembers>

    suspend fun getById(id: Long): SeriesGroupWithMembers?

    /**
     * Assigns [mangaIds] to the series named [name] (case-insensitively reusing an existing group
     * if present). Returns the target series id along with any previously non-empty series ids that
     * became empty and were deleted.
     */
    suspend fun assignToSeries(name: String, mangaIds: List<Long>): AssignResult

    /**
     * Replaces the member list of [seriesId] with [mangaIds], preserving existing reading order for
     * retained members and appending new additions at the end. Returns any deleted empty group ids.
     */
    suspend fun setMembers(seriesId: Long, mangaIds: List<Long>): List<Long>

    /** Removes [mangaIds] from whichever series they belong to, returning deleted empty group ids. */
    suspend fun removeMembers(mangaIds: List<Long>): List<Long>

    /** Updates [SeriesGroupMember.sortOrder] within [seriesId] to match [orderedMangaIds]. */
    suspend fun reorderMembers(seriesId: Long, orderedMangaIds: List<Long>)

    /** Renames [seriesId] to [newName] unless another series already uses that name. */
    suspend fun rename(seriesId: Long, newName: String): RenameResult

    /** Sets the cover state for [seriesId]. */
    suspend fun setCover(
        seriesId: Long,
        coverUpdatedAt: Long,
        coverMangaId: Long?,
        coverUrl: String? = null,
    )

    /** Deletes [seriesId] and all of its member links. */
    suspend fun deleteGroup(seriesId: Long)

    /** Restores a backed-up series group and its ordered members. */
    suspend fun restoreGroup(
        name: String,
        coverUpdatedAt: Long,
        coverMangaId: Long?,
        coverUrl: String? = null,
        members: List<Pair<Long, Int>>,
    ): RestoreResult

    data class AssignResult(
        val seriesId: Long,
        val deletedEmptyGroupIds: List<Long>,
    )

    sealed interface RenameResult {
        data object Success : RenameResult
        data object BlankName : RenameResult
        data object DuplicateName : RenameResult
        data object NotFound : RenameResult
    }

    data class RestoreResult(
        val seriesId: Long,
        val shouldWriteCustomCover: Boolean,
    )
}
