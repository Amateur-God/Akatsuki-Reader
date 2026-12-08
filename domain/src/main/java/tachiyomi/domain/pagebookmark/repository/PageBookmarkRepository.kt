package tachiyomi.domain.pagebookmark.repository

import kotlinx.coroutines.flow.Flow
import tachiyomi.domain.pagebookmark.model.PageBookmark

// KMK -->
interface PageBookmarkRepository {
    suspend fun getBookmarksByMangaId(mangaId: Long): List<PageBookmark>
    fun getBookmarksByMangaIdAsFlow(mangaId: Long): Flow<List<PageBookmark>>
    suspend fun isBookmarked(mangaId: Long, chapterId: Long, pageIndex: Int): Boolean
    suspend fun insert(bookmark: PageBookmark)
    suspend fun delete(mangaId: Long, chapterId: Long, pageIndex: Int)
}
// KMK <--
