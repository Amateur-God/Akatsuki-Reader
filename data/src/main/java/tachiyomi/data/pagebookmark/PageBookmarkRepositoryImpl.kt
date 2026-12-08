package tachiyomi.data.pagebookmark

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.pagebookmark.model.PageBookmark
import tachiyomi.domain.pagebookmark.repository.PageBookmarkRepository

// KMK -->
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class PageBookmarkRepositoryImpl(
    private val handler: DatabaseHandler,
) : PageBookmarkRepository {

    override suspend fun getBookmarksByMangaId(mangaId: Long): List<PageBookmark> {
        return handler.awaitList { page_bookmarkQueries.getBookmarksByMangaId(mangaId, PageBookmarkMapper::mapPageBookmark) }
    }

    override fun getBookmarksByMangaIdAsFlow(mangaId: Long): Flow<List<PageBookmark>> {
        return handler.subscribeToList { page_bookmarkQueries.getBookmarksByMangaId(mangaId, PageBookmarkMapper::mapPageBookmark) }
    }

    override suspend fun isBookmarked(mangaId: Long, chapterId: Long, pageIndex: Int): Boolean {
        if (pageIndex < 0) return false
        return handler.awaitOneOrNull {
            page_bookmarkQueries.getBookmark(
                mangaId = mangaId,
                chapterId = chapterId,
                pageIndex = pageIndex.toLong(),
                mapper = PageBookmarkMapper::mapPageBookmark,
            )
        } != null
    }

    override suspend fun insert(bookmark: PageBookmark) {
        handler.await {
            page_bookmarkQueries.insert(
                mangaId = bookmark.mangaId,
                chapterId = bookmark.chapterId,
                pageIndex = bookmark.pageIndex.toLong(),
            )
        }
    }

    override suspend fun delete(mangaId: Long, chapterId: Long, pageIndex: Int) {
        if (pageIndex < 0) return
        handler.await {
            page_bookmarkQueries.delete(
                mangaId = mangaId,
                chapterId = chapterId,
                pageIndex = pageIndex.toLong(),
            )
        }
    }
}

object PageBookmarkMapper {
    fun mapPageBookmark(
        mangaId: Long,
        chapterId: Long,
        pageIndex: Long,
    ): PageBookmark = PageBookmark(
        mangaId = mangaId,
        chapterId = chapterId,
        pageIndex = pageIndex.toInt(),
    )
}
// KMK <--
