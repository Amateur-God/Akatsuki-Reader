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
}
