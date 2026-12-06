package tachiyomi.source.local.metadata

data class LocalChapterSortKey(
    val chapterNumber: Float,
    val fileName: String,
    val author: String? = null,
    val title: String? = null,
)

fun compareLocalChapterSortKeys(
    first: LocalChapterSortKey,
    second: LocalChapterSortKey,
    naturalOrder: (String, String) -> Int,
): Int {
    val byNumber = second.chapterNumber.coerceAtLeast(0f)
        .compareTo(first.chapterNumber.coerceAtLeast(0f))
    if (byNumber != 0) return byNumber

    if (!first.author.isNullOrBlank() || !second.author.isNullOrBlank()) {
        val byAuthor = naturalOrder(second.author.orEmpty(), first.author.orEmpty())
        if (byAuthor != 0) return byAuthor

        val byTitle = naturalOrder(second.title.orEmpty(), first.title.orEmpty())
        if (byTitle != 0) return byTitle
    }
    return naturalOrder(second.fileName, first.fileName)
}
