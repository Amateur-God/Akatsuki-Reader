package eu.kanade.tachiyomi.data.download

data class LocalChapterDirNames(
    val mangaDirName: String,
    val chapterDirName: String,
)

fun localChapterDirNames(chapterUrl: String, preferredMangaDirFound: Boolean): LocalChapterDirNames? {
    // A missing title-derived directory changes which parent is tried first, never the chapter's
    // stored identity. The flag remains an input to pin that non-custom-root regression.
    val splitUrl = chapterUrl.split('/', limit = 2)
    if (splitUrl.size < 2) return null
    return LocalChapterDirNames(splitUrl[0], splitUrl[1])
}
