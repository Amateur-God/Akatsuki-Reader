package tachiyomi.domain.pagebookmark.model

// KMK -->
/** One bookmarked image page inside one chapter. [pageIndex] is zero-based in the chapter's source page order. */
data class PageBookmark(
    val mangaId: Long,
    val chapterId: Long,
    val pageIndex: Int,
) {
    init {
        require(mangaId > 0L) { "mangaId must be positive" }
        require(chapterId > 0L) { "chapterId must be positive" }
        require(pageIndex >= 0) { "pageIndex must not be negative" }
    }
}
// KMK <--
