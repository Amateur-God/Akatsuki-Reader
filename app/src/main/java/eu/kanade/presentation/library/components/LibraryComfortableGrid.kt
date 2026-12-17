package eu.kanade.presentation.library.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import eu.kanade.tachiyomi.ui.library.LibraryDisplayEntry
import exh.util.isLewd
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.MangaCover

@Composable
internal fun LibraryComfortableGrid(
    items: List<LibraryDisplayEntry>,
    columns: Int,
    contentPadding: PaddingValues,
    selection: Set<Long>,
    onClick: (LibraryManga) -> Unit,
    onLongClick: (LibraryManga) -> Unit,
    onClickContinueReading: ((LibraryManga) -> Unit)?,
    searchQuery: String?,
    onGlobalSearchClicked: () -> Unit,
    // KMK -->
    usePanoramaCover: Boolean = false,
    // KMK <--
    onClickSeriesFolder: (Long) -> Unit = {},
    onLongClickSeriesFolder: (Long) -> Unit = {},
) {
    val isSearching = !searchQuery.isNullOrBlank()
    LazyLibraryGrid(
        modifier = Modifier.fillMaxSize(),
        columns = columns,
        contentPadding = contentPadding,
    ) {
        globalSearchItem(searchQuery, onGlobalSearchClicked)

        items(
            items = items,
            key = { it.key },
            contentType = { entry ->
                when (entry) {
                    is LibraryDisplayEntry.MangaItem -> "library_comfortable_grid_item"
                    is LibraryDisplayEntry.SeriesFolder -> "library_series_folder_comfortable_item"
                }
            },
        ) { entry ->
            when (entry) {
                is LibraryDisplayEntry.MangaItem -> {
                    val libraryItem = entry.item
                    val manga = libraryItem.libraryManga.manga
                    // coverLastModified is the signal every cover change bumps, and it is part of the Coil
                    // cache key. Keyed on the id alone, an edited cover left the key unchanged and the
                    // memory cache kept serving the old one until the process restarted.
                    val coverData = remember(manga.id, manga.coverLastModified) {
                        MangaCover(
                            mangaId = manga.id,
                            sourceId = manga.source,
                            isMangaFavorite = manga.favorite,
                            ogUrl = manga.thumbnailUrl,
                            lastModified = manga.coverLastModified,
                        )
                    }
                    MangaComfortableGridItem(
                        isSelected = manga.id in selection,
                        title = manga.title,
                        isLewd = manga.isLewd(),
                        coverData = coverData,
                        coverBadgeStart = {
                            DownloadsBadge(count = libraryItem.downloadCount)
                            UnreadBadge(count = libraryItem.unreadCount)
                        },
                        coverBadgeEnd = {
                            if (isSearching && entry.seriesName != null) {
                                SeriesTagBadge(seriesName = entry.seriesName)
                            }
                            LanguageBadge(
                                isLocal = libraryItem.isLocal,
                                sourceLanguage = libraryItem.sourceLanguage,
                                // KMK -->
                                useLangIcon = libraryItem.useLangIcon,
                                // KMK <--
                            )
                            // KMK -->
                            SourceIconBadge(source = libraryItem.source)
                            // KMK <--
                        },
                        onLongClick = { onLongClick(libraryItem.libraryManga) },
                        onClick = { onClick(libraryItem.libraryManga) },
                        onClickContinueReading = if (onClickContinueReading != null && libraryItem.unreadCount > 0) {
                            { onClickContinueReading(libraryItem.libraryManga) }
                        } else {
                            null
                        },
                        // KMK -->
                        usePanoramaCover = usePanoramaCover,
                        // KMK <--
                    )
                }

                is LibraryDisplayEntry.SeriesFolder -> {
                    val isSelected = entry.memberIds.isNotEmpty() && entry.memberIds.all { it in selection }
                    SeriesFolderComfortableGridItem(
                        entry = entry,
                        isSelected = isSelected,
                        coverBadgeStart = {
                            DownloadsBadge(count = entry.totalDownloadCount)
                            UnreadBadge(count = entry.totalUnreadCount)
                        },
                        coverBadgeEnd = {
                            SeriesCountBadge(count = entry.memberCount)
                        },
                        onClick = { onClickSeriesFolder(entry.seriesId) },
                        onLongClick = { onLongClickSeriesFolder(entry.seriesId) },
                        onClickContinueReading = if (onClickContinueReading != null && entry.continueReadingItem != null) {
                            { onClickContinueReading(entry.continueReadingItem.libraryManga) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}
