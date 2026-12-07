import eu.kanade.tachiyomi.ui.manga.SequelPrequelLibrarySnapshot
import eu.kanade.tachiyomi.ui.manga.SequelPrequelSourceReference
import eu.kanade.tachiyomi.ui.manga.SequelPrequelTrackedReference
import eu.kanade.tachiyomi.ui.manga.matchingSequelPrequelMangaId
import eu.kanade.tachiyomi.ui.manga.sequelPrequelEntryKey

private fun check(condition: Boolean, message: String) {
    if (!condition) error("FAIL: $message")
    println("ok: $message")
}

fun main() {
    val sameTitleOtherSeries = SequelPrequelLibrarySnapshot(
        sourceReferences = listOf(SequelPrequelSourceReference(7, "manga-version", 1)),
        trackedReferences = listOf(SequelPrequelTrackedReference(3, 100, 1)),
    )
    check(
        matchingSequelPrequelMangaId("novel-version", 3, 200, 7, sameTitleOtherSeries) == null,
        "exact title coincidences never count; caller checked title but identity differs",
    )

    check(
        matchingSequelPrequelMangaId("/manga/42", null, null, 7, SequelPrequelLibrarySnapshot(
            sourceReferences = listOf(SequelPrequelSourceReference(7, "/manga/42", 912)),
        )) == 912L,
        "same source + url identifies library series",
    )
    check(
        matchingSequelPrequelMangaId("/manga/42", null, null, 8, SequelPrequelLibrarySnapshot(
            sourceReferences = listOf(SequelPrequelSourceReference(7, "/manga/42", 912)),
        )) == null,
        "same url on another source is not the same series",
    )
    check(
        matchingSequelPrequelMangaId("/manga/43", null, null, 7, SequelPrequelLibrarySnapshot(
            sourceReferences = listOf(SequelPrequelSourceReference(7, "/manga/42", 912)),
        )) == null,
        "same title cannot substitute for matching url",
    )

    val tracked = SequelPrequelLibrarySnapshot(
        trackedReferences = listOf(
            SequelPrequelTrackedReference(3, 100, 1),
            SequelPrequelTrackedReference(3, 200, 2),
            SequelPrequelTrackedReference(4, 200, 3),
        ),
    )
    check(
        matchingSequelPrequelMangaId("https://tracker/200", 3, 200, null, tracked) == 2L,
        "tracker id + remote id identifies library series",
    )
    check(
        matchingSequelPrequelMangaId("https://tracker/200", 3, 201, null, tracked) == null,
        "another remote id with the same name is not a match",
    )
    check(
        matchingSequelPrequelMangaId("https://tracker/200", 4, 200, null, tracked) == 3L,
        "remote id is scoped to its tracker",
    )
    check(
        matchingSequelPrequelMangaId("https://tracker/200", 3, 0, null, tracked) == null,
        "remote id zero does not match",
    )
    check(
        matchingSequelPrequelMangaId("https://tracker/200", 3, null, null, SequelPrequelLibrarySnapshot(
            trackedReferences = listOf(SequelPrequelTrackedReference(3, 0, 42, "https://tracker/200")),
        )) == 42L,
        "exact remote url fallback when numeric id is unavailable",
    )
    check(
        matchingSequelPrequelMangaId("https://tracker/200/Title", 3, null, null, SequelPrequelLibrarySnapshot(
            trackedReferences = listOf(SequelPrequelTrackedReference(3, 0, 42, "https://tracker/200")),
        )) == null,
        "remote url fallback is exact, not substring",
    )
    check(sequelPrequelEntryKey("PREQUEL", "/manga/42") == "PREQUEL\u0000/manga/42", "render key excludes title")
}
