package eu.kanade.tachiyomi.ui.library

import androidx.compose.runtime.Immutable
import tachiyomi.domain.manga.model.MangaCover

/** Display model rendered inside library grids/lists after series folding is applied. */
@Immutable
sealed interface LibraryDisplayEntry {
    val key: String

    @Immutable
    data class MangaItem(
        val item: LibraryItem,
        val seriesName: String? = null,
    ) : LibraryDisplayEntry {
        override val key: String = "manga_${item.id}"
    }

    @Immutable
    data class SeriesFolder(
        val seriesId: Long,
        val name: String,
        val members: List<LibraryItem>,
        val coverChoice: SeriesFolderPolicy.CoverChoice,
        val coverManga: MangaCover?,
        val previewCovers: List<Pair<MangaCover, Boolean>>,
        val totalUnreadCount: Long,
        val totalDownloadCount: Long,
        val continueReadingItem: LibraryItem?,
        val isLewd: Boolean,
    ) : LibraryDisplayEntry {
        override val key: String = "series_$seriesId"
        val memberCount: Int get() = members.size
        val memberIds: List<Long> get() = members.map { it.id }
    }
}
