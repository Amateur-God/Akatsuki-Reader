import eu.kanade.tachiyomi.data.download.LocalChapterDirNames
import eu.kanade.tachiyomi.data.download.localChapterDirNames

private var failures = 0

private fun check(label: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "ok:" else "FAIL:"} $label (expected=$expected actual=$actual)")
}

fun main() {
    check(
        "missing title-derived directory does not hide the real local path",
        localChapterDirNames("actual-manga-folder/chapter.cbz", preferredMangaDirFound = false),
        LocalChapterDirNames("actual-manga-folder", "chapter.cbz"),
    )
    check(
        "title-derived lookup uses the same path identity",
        localChapterDirNames("actual-manga-folder/chapter.cbz", preferredMangaDirFound = true),
        LocalChapterDirNames("actual-manga-folder", "chapter.cbz"),
    )
    check(
        "directory chapter keeps its nested relative path",
        localChapterDirNames("manga/volume/pages", preferredMangaDirFound = false),
        LocalChapterDirNames("manga", "volume/pages"),
    )
    check("malformed local url has no file to delete", localChapterDirNames("chapter", false), null)

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}
