package eu.kanade.presentation.reader

// KMK -->
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.tachiyomi.ui.reader.PageBookmarkListItem
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.FastScrollLazyColumn
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun PageBookmarksDialog(
    bookmarks: List<PageBookmarkListItem>,
    onDismissRequest: () -> Unit,
    onOpenBookmark: (PageBookmarkListItem) -> Unit,
    onDeleteBookmark: (PageBookmarkListItem) -> Unit,
) {
    AdaptiveSheet(onDismissRequest = onDismissRequest) {
        FastScrollLazyColumn(
            modifier = Modifier.heightIn(min = 120.dp, max = 500.dp),
            contentPadding = PaddingValues(vertical = 16.dp),
        ) {
            if (bookmarks.isEmpty()) {
                item(key = "page-bookmarks-empty") {
                    Text(
                        text = stringResource(KMR.strings.page_bookmarks_empty),
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(
                items = bookmarks,
                key = { "page-bookmark-${it.mangaId}-${it.chapterId}-${it.pageIndex}" },
            ) { bookmark ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenBookmark(bookmark) }
                        .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            KMR.strings.page_bookmark_chapter_page,
                            bookmark.chapterName,
                            bookmark.pageIndex + 1,
                        ),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    IconButton(onClick = { onDeleteBookmark(bookmark) }) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = stringResource(MR.strings.action_delete),
                        )
                    }
                }
            }
        }
    }
}
// KMK <--
