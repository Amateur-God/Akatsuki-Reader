package eu.kanade.tachiyomi.ui.library

import tachiyomi.domain.series.model.SeriesGroup
import tachiyomi.domain.series.model.SeriesGroupWithMembers

/**
 * Pure, Android-free policy governing how custom series folders fold into library tabs,
 * compute aggregate counts/badges, choose covers, and reorder members.
 */
object SeriesFolderPolicy {

    /** Lightweight projection of a filtered library entry used for folding and aggregation. */
    data class MemberSnapshot(
        val mangaId: Long,
        val unreadCount: Long,
        val downloadCount: Long,
        val isLewd: Boolean,
    )

    /** Folder cover priority: gallery file > image URL > picked member manga > 2x2 collage of first members. */
    sealed interface CoverChoice {
        data class CustomFile(
            val seriesId: Long,
            val path: String,
            val updatedAt: Long,
            val isLewd: Boolean,
        ) : CoverChoice

        data class CustomUrl(
            val seriesId: Long,
            val url: String,
            val updatedAt: Long,
            val isLewd: Boolean,
        ) : CoverChoice

        data class MemberManga(
            val mangaId: Long,
            val isLewd: Boolean,
        ) : CoverChoice

        data class Collage(
            val previewMangaIds: List<Long>,
        ) : CoverChoice
    }

    /** Entry produced by folding a sorted list of category manga ids. */
    sealed interface FoldedEntry {
        data class MangaEntry(val mangaId: Long) : FoldedEntry

        data class FolderEntry(
            val seriesId: Long,
            val name: String,
            val orderedMemberIds: List<Long>,
        ) : FoldedEntry
    }

    /**
     * Resolves filtered, favorited members of [groupWithMembers] in their persisted reading order.
     */
    fun orderedActiveMemberIds(
        groupWithMembers: SeriesGroupWithMembers,
        activeMangaIds: Set<Long>,
    ): List<Long> {
        return groupWithMembers.members
            .asSequence()
            .filter { it.mangaId in activeMangaIds }
            .sortedWith(compareBy({ it.sortOrder }, { it.mangaId }))
            .map { it.mangaId }
            .toList()
    }

    /**
     * Replaces series members inside [orderedCategoryMangaIds] with a single [FoldedEntry.FolderEntry]
     * anchored at the first encountered member. When [isSearching] is true, items are kept flat so
     * search results remain directly accessible.
     */
    fun foldCategoryItems(
        orderedCategoryMangaIds: List<Long>,
        seriesByMangaId: Map<Long, SeriesGroupWithMembers>,
        activeMembersBySeriesId: Map<Long, List<Long>>,
        isSearching: Boolean,
    ): List<FoldedEntry> {
        if (isSearching || seriesByMangaId.isEmpty()) {
            return orderedCategoryMangaIds.map { FoldedEntry.MangaEntry(it) }
        }

        val seenSeries = HashSet<Long>()
        val result = ArrayList<FoldedEntry>(orderedCategoryMangaIds.size)
        for (mangaId in orderedCategoryMangaIds) {
            val series = seriesByMangaId[mangaId]
            if (series == null) {
                result += FoldedEntry.MangaEntry(mangaId)
                continue
            }
            val seriesId = series.group.id
            if (!seenSeries.add(seriesId)) {
                continue
            }
            val members = activeMembersBySeriesId[seriesId].orEmpty()
                .ifEmpty { listOf(mangaId) }
            result += FoldedEntry.FolderEntry(
                seriesId = seriesId,
                name = series.group.name,
                orderedMemberIds = members,
            )
        }
        return result
    }

    /** Normalizes a pasted cover URL, accepting http://, https://, or file:// locations. */
    fun normalizeCoverUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        val schemePrefix = when {
            lower.startsWith("https://") -> "https://"
            lower.startsWith("http://") -> "http://"
            lower.startsWith("file://") -> "file://"
            else -> return null
        }
        val body = trimmed.substring(schemePrefix.length)
        if (body.isBlank()) return null
        // Preserve normalized lowercase scheme prefix with original host/path casing.
        return schemePrefix + body
    }

    /** Resolves which cover representation to render for [group]. */
    fun resolveCoverChoice(
        group: SeriesGroup,
        orderedMembers: List<MemberSnapshot>,
        customCoverPath: String?,
    ): CoverChoice {
        val anyLewd = orderedMembers.any { it.isLewd }
        if (!customCoverPath.isNullOrBlank()) {
            return CoverChoice.CustomFile(
                seriesId = group.id,
                path = customCoverPath,
                updatedAt = group.coverUpdatedAt,
                isLewd = anyLewd,
            )
        }
        val normalizedUrl = normalizeCoverUrl(group.coverUrl)
        if (normalizedUrl != null) {
            return CoverChoice.CustomUrl(
                seriesId = group.id,
                url = normalizedUrl,
                updatedAt = group.coverUpdatedAt,
                isLewd = anyLewd,
            )
        }
        val pickedManga = group.coverMangaId?.let { id ->
            orderedMembers.firstOrNull { it.mangaId == id }
        }
        if (pickedManga != null) {
            return CoverChoice.MemberManga(
                mangaId = pickedManga.mangaId,
                isLewd = pickedManga.isLewd,
            )
        }
        return CoverChoice.Collage(
            previewMangaIds = orderedMembers.take(4).map { it.mangaId },
        )
    }

    fun totalUnreadCount(members: List<MemberSnapshot>): Long =
        members.sumOf { it.unreadCount.coerceAtLeast(0L) }

    fun totalDownloadCount(members: List<MemberSnapshot>): Long =
        members.sumOf { it.downloadCount.coerceAtLeast(0L) }

    /** First unread title in reading order, backing the folder card's resume button. */
    fun continueReadingMangaId(members: List<MemberSnapshot>): Long? =
        members.firstOrNull { it.unreadCount > 0L }?.mangaId

    /** Returns ungrouped manga ids so category-level "Select all" never silently grabs hidden folder members. */
    fun selectableEntryIds(foldedEntries: List<FoldedEntry>): List<Long> =
        foldedEntries.filterIsInstance<FoldedEntry.MangaEntry>().map { it.mangaId }

    /** Returns every distinct manga id reachable in [foldedEntries] for random-entry picking. */
    fun randomCandidateIds(foldedEntries: List<FoldedEntry>): List<Long> =
        foldedEntries.flatMap { entry ->
            when (entry) {
                is FoldedEntry.MangaEntry -> listOf(entry.mangaId)
                is FoldedEntry.FolderEntry -> entry.orderedMemberIds
            }
        }.distinct()

    /** Toggles all [folderMemberIds] inside [currentSelection]. */
    fun toggleFolderSelection(
        currentSelection: Set<Long>,
        folderMemberIds: List<Long>,
    ): Set<Long> {
        if (folderMemberIds.isEmpty()) return currentSelection
        val allSelected = folderMemberIds.all { it in currentSelection }
        return if (allSelected) {
            currentSelection - folderMemberIds.toSet()
        } else {
            currentSelection + folderMemberIds
        }
    }

    /** Moves an element within a series reading-order list safely. */
    fun <T> moveItem(items: List<T>, fromIndex: Int, toIndex: Int): List<T> {
        if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex) {
            return items
        }
        val mutable = items.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable.toList()
    }
}
