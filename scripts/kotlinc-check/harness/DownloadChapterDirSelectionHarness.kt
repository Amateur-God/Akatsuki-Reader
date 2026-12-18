import eu.kanade.tachiyomi.data.download.cacheNamesToForgetAfterDelete
import eu.kanade.tachiyomi.data.download.chapterCacheNamesToForget
import eu.kanade.tachiyomi.data.download.chapterDirsToDelete

private fun check(condition: Boolean, message: String) {
    if (!condition) error("FAIL: $message")
    println("ok: $message")
}

fun main() {
    check(
        chapterDirsToDelete(
            selected = listOf("shared-source/shared-name/ch1", "shared-source/shared-name/ch2"),
            protectedLocations = setOf("shared-source/shared-name/ch2", "shared-source/shared-name/ch3"),
        ) == listOf("shared-source/shared-name/ch1"),
        "only chapters not referenced by another same-named series are deleted",
    )
    check(
        chapterDirsToDelete(listOf("manga/ch1"), setOf("manga/ch1")) == emptyList<String>(),
        "a chapter shared by another series is left intact",
    )
    check(
        chapterDirsToDelete(
            listOf("source-a/shared-name/ch1"),
            setOf("source-a/shared-name/cover.jpg", "source-b/shared-name/ch1", "source-a/other-name/ch1"),
        ) == listOf("source-a/shared-name/ch1"),
        "legitimate shared-source files are not broadened or accidentally protected by title alone",
    )
    check(
        chapterDirsToDelete(listOf("manga/ch2", "manga/ch1", "manga/ch2"), emptySet()) ==
            listOf("manga/ch2", "manga/ch1"),
        "duplicates are removed without reordering",
    )
    check(chapterDirsToDelete(emptyList(), setOf("manga/ch1")) == emptyList<String>(), "nothing selected deletes nothing")

    check(
        chapterCacheNamesToForget(
            deletedDirNames = listOf("Chapter 1.cbz"),
            validNamesByChapter = listOf(listOf("Chapter 1", "Chapter 1.cbz")),
        ) == listOf("Chapter 1", "Chapter 1.cbz"),
        "a deleted CBZ forgets the bare cache name as well as the on-disk one",
    )
    check(
        chapterCacheNamesToForget(
            deletedDirNames = listOf("Chapter 2"),
            validNamesByChapter = listOf(listOf("Chapter 2", "Chapter 2.cbz")),
        ) == listOf("Chapter 2", "Chapter 2.cbz"),
        "a deleted folder forgets every spelling of its chapter",
    )
    check(
        chapterCacheNamesToForget(
            deletedDirNames = listOf("legacy-name", ""),
            validNamesByChapter = listOf(listOf("Chapter 1", "Chapter 1.cbz")),
        ) == listOf("legacy-name"),
        "an unclaimed legacy directory is forgotten by its exact name and empty names are dropped",
    )
    check(
        chapterCacheNamesToForget(
            deletedDirNames = listOf("A.cbz", "A"),
            validNamesByChapter = listOf(listOf("A", "A.cbz")),
        ) == listOf("A", "A.cbz"),
        "the same chapter deleted under two spellings is returned once",
    )
    check(
        cacheNamesToForgetAfterDelete(
            deletedDirNames = listOf("Chapter 1.cbz"),
            validNamesByChapter = listOf(listOf("Chapter 1", "Chapter 1.cbz")),
        ) == listOf(
            "Chapter 1",
            "Chapter 1.cbz",
            "Chapter 1_upscale_tmp",
            "Chapter 1_upscale_cbz_tmp",
            "Chapter 1_upscale_old",
            "Chapter 1.cbz_upscale_tmp",
            "Chapter 1.cbz_upscale_cbz_tmp",
            "Chapter 1.cbz_upscale_old",
        ),
        "a deleted chapter forgets its upscale siblings too, so no phantom chapter stays indexed",
    )
    check(
        cacheNamesToForgetAfterDelete(
            deletedDirNames = emptyList(),
            validNamesByChapter = listOf(listOf("Chapter 1")),
        ).isEmpty(),
        "a no-op delete forgets nothing",
    )
}
