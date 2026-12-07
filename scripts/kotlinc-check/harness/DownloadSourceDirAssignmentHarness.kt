import eu.kanade.tachiyomi.data.download.DownloadSourceDirAssignment

fun main() {
    var failures = 0
    fun check(name: String, actual: Any?, expected: Any?) {
        val ok = actual == expected
        if (!ok) failures++
        println("${if (ok) "ok" else "FAIL"}: $name expected=$expected actual=$actual")
    }

    val builtIn = "Komga (ALL)" to 6918L
    val delegated = "Komga (ALL)" to 914_800_001L
    val unrelated = "MangaDex (EN)" to 2L
    val sharedMap = DownloadSourceDirAssignment.sourceIdsByDirName(listOf(builtIn, delegated, unrelated))

    check("shared directory key", sharedMap.keys.contains("komga (all)"), true)
    check("shared directory ids", sharedMap["komga (all)"].orEmpty().toSet(), setOf(6918L, 914_800_001L))
    check("unrelated source id", sharedMap["mangadex (en)"], listOf(2L))

    val sharedDisk = listOf("Komga (ALL)", "MangaDex (EN)", "Removed Source (EN)", "", " ")
    val assigned = DownloadSourceDirAssignment.assignDiskDirs(sharedDisk, sharedMap)
    check(
        "shared + unrelated + removed + blank reconstruction",
        assigned.toMap().let { map ->
            map[6918L] == "Komga (ALL)" &&
                map[914_800_001L] == "Komga (ALL)" &&
                map[2L] == "MangaDex (EN)" &&
                map.size == 3
        },
        true,
    )
    check("shared physical directory has two logical owners", assigned.count { it.second == "Komga (ALL)" }, 2)
    check("removed directory not assigned", assigned.any { it.second == "Removed Source (EN)" }, false)
    check("blank directories not assigned", assigned.any { it.second.isBlank() }, false)

    run {
        val sharedChapter = DownloadSourceDirAssignment.ChapterLocation(
            sourceRoot = "Komga (ALL)",
            mangaName = "Book",
            chapterName = "Chapter 1",
        )
        check(
            "global total counts shared physical chapters once",
            DownloadSourceDirAssignment.totalChapterCount(
                listOf(
                    sharedChapter,
                    sharedChapter,
                    sharedChapter,
                    sharedChapter.copy(chapterName = "Chapter 2"),
                    sharedChapter.copy(sourceRoot = "MangaDex (EN)"),
                ),
            ),
            3,
        )
    }

    check(
        "case-insensitive matching preserves actual disk spelling",
        DownloadSourceDirAssignment.assignDiskDirs(
            listOf("KOMGA (all)"),
            DownloadSourceDirAssignment.sourceIdsByDirName(listOf(builtIn, delegated)),
        ).toSet(),
        setOf(6918L to "KOMGA (all)", 914_800_001L to "KOMGA (all)"),
    )

    check(
        "one shared source name does not erase distinct sources",
        DownloadSourceDirAssignment.assignDiskDirs(
            listOf("Komga (ALL)", "MangaDex (EN)"),
            sharedMap,
        ).toMap().keys,
        setOf(6918L, 914_800_001L, 2L),
    )

    if (failures > 0) error("$failures failed checks")
    println("ALL PASS")
}
