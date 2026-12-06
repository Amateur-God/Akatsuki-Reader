import tachiyomi.source.local.metadata.LocalChapterSortKey
import tachiyomi.source.local.metadata.compareLocalChapterSortKeys

private var failures = 0
private val naturalOrder: (String, String) -> Int = { first, second -> first.compareTo(second, ignoreCase = true) }

private fun check(label: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "ok:" else "FAIL:"} $label (expected=$expected actual=$actual)")
}

private fun sorted(keys: List<LocalChapterSortKey>) = keys.sortedWith { first, second ->
    compareLocalChapterSortKeys(first, second, naturalOrder)
}

fun main() {
    val zoe = LocalChapterSortKey(0f, "a.epub", "Zoe", "First")
    val aaron = LocalChapterSortKey(0f, "z.epub", "Aaron", "Second")
    check(
        "unnumbered EPUBs sort by author",
        sorted(listOf(zoe, aaron)).map { it.author },
        listOf("Zoe", "Aaron"),
    )

    val alpha = LocalChapterSortKey(0f, "z.epub", "Same", "Alpha")
    val zulu = LocalChapterSortKey(0f, "a.epub", "Same", "Zulu")
    check(
        "embedded title breaks author ties",
        sorted(listOf(alpha, zulu)).map { it.title },
        listOf("Zulu", "Alpha"),
    )

    val volumeTwo = LocalChapterSortKey(2f, "a.epub", "Aaron")
    val volumeTen = LocalChapterSortKey(10f, "z.epub", "Zoe")
    check(
        "volume number stays primary",
        sorted(listOf(volumeTwo, volumeTen)).map { it.chapterNumber },
        listOf(10f, 2f),
    )

    val fileAlpha = LocalChapterSortKey(0f, "Alpha")
    val fileZulu = LocalChapterSortKey(0f, "Zulu")
    check(
        "missing metadata keeps filename fallback",
        sorted(listOf(fileAlpha, fileZulu)).map { it.fileName },
        listOf("Zulu", "Alpha"),
    )

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}
