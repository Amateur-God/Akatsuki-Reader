// Pure-JVM assertions for custom series folder grouping, cover resolution, badge totals, and reading-order moves.
// Run with: scripts/kotlinc-check/run-harness.sh SeriesFolderPolicy
import eu.kanade.tachiyomi.ui.library.SeriesFolderPolicy
import tachiyomi.domain.series.model.SeriesGroup
import tachiyomi.domain.series.model.SeriesGroupMember
import tachiyomi.domain.series.model.SeriesGroupWithMembers
import kotlin.system.exitProcess

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
    if (!ok) failures++
}

fun main() {
    val narutoGroup = SeriesGroup(
        id = 10L,
        name = "Naruto",
        coverUpdatedAt = 555L,
        coverMangaId = 2L,
    )
    val naruto = SeriesGroupWithMembers(
        group = narutoGroup,
        members = listOf(
            SeriesGroupMember(seriesId = 10L, mangaId = 3L, sortOrder = 2),
            SeriesGroupMember(seriesId = 10L, mangaId = 1L, sortOrder = 0),
            SeriesGroupMember(seriesId = 10L, mangaId = 2L, sortOrder = 1),
            SeriesGroupMember(seriesId = 10L, mangaId = 99L, sortOrder = 3),
        ),
    )

    // --- orderedActiveMemberIds ---
    val activeIds = setOf(1L, 2L, 3L, 5L, 6L)
    val orderedMembers = SeriesFolderPolicy.orderedActiveMemberIds(naruto, activeIds)
    check("orderedActiveMemberIds filters and sorts by sortOrder", orderedMembers, listOf(1L, 2L, 3L))

    // --- foldCategoryItems ---
    val seriesByMangaId = mapOf(
        1L to naruto,
        2L to naruto,
        3L to naruto,
    )
    val activeMembersBySeriesId = mapOf(10L to orderedMembers)
    val folded = SeriesFolderPolicy.foldCategoryItems(
        orderedCategoryMangaIds = listOf(5L, 2L, 1L, 6L, 3L),
        seriesByMangaId = seriesByMangaId,
        activeMembersBySeriesId = activeMembersBySeriesId,
        isSearching = false,
    )
    check(
        "foldCategoryItems anchors folder at first seen member",
        folded,
        listOf(
            SeriesFolderPolicy.FoldedEntry.MangaEntry(5L),
            SeriesFolderPolicy.FoldedEntry.FolderEntry(10L, "Naruto", listOf(1L, 2L, 3L)),
            SeriesFolderPolicy.FoldedEntry.MangaEntry(6L),
        ),
    )

    val uncollapsedSearch = SeriesFolderPolicy.foldCategoryItems(
        orderedCategoryMangaIds = listOf(5L, 2L, 1L, 6L, 3L),
        seriesByMangaId = seriesByMangaId,
        activeMembersBySeriesId = activeMembersBySeriesId,
        isSearching = true,
    )
    check(
        "foldCategoryItems keeps search results flat",
        uncollapsedSearch,
        listOf(5L, 2L, 1L, 6L, 3L).map { SeriesFolderPolicy.FoldedEntry.MangaEntry(it) },
    )

    // --- resolveCoverChoice priority: custom file > picked member > 2x2 collage ---
    val snapshots = listOf(
        SeriesFolderPolicy.MemberSnapshot(mangaId = 1L, unreadCount = 0L, downloadCount = 1L, isLewd = false),
        SeriesFolderPolicy.MemberSnapshot(mangaId = 2L, unreadCount = 4L, downloadCount = 2L, isLewd = false),
        SeriesFolderPolicy.MemberSnapshot(mangaId = 3L, unreadCount = 7L, downloadCount = 0L, isLewd = true),
    )
    check(
        "resolveCoverChoice prefers custom file over URL and picked member",
        SeriesFolderPolicy.resolveCoverChoice(
            narutoGroup.copy(coverUrl = "https://example.com/naruto.jpg"),
            snapshots,
            "/cache/series_10",
        ),
        SeriesFolderPolicy.CoverChoice.CustomFile(10L, "/cache/series_10", 555L, isLewd = true),
    )
    check(
        "resolveCoverChoice selects normalized cover URL over picked member",
        SeriesFolderPolicy.resolveCoverChoice(
            narutoGroup.copy(coverUrl = " HTTPS://Example.com/cover.png "),
            snapshots,
            null,
        ),
        SeriesFolderPolicy.CoverChoice.CustomUrl(10L, "https://Example.com/cover.png", 555L, isLewd = true),
    )
    check(
        "resolveCoverChoice falls back to picked member when coverUrl is invalid",
        SeriesFolderPolicy.resolveCoverChoice(
            narutoGroup.copy(coverUrl = "not-a-url"),
            snapshots,
            null,
        ),
        SeriesFolderPolicy.CoverChoice.MemberManga(mangaId = 2L, isLewd = false),
    )
    check(
        "normalizeCoverUrl rejects empty scheme bodies",
        SeriesFolderPolicy.normalizeCoverUrl("https://   "),
        null,
    )
    check(
        "resolveCoverChoice falls back to picked member manga",
        SeriesFolderPolicy.resolveCoverChoice(narutoGroup, snapshots, null),
        SeriesFolderPolicy.CoverChoice.MemberManga(mangaId = 2L, isLewd = false),
    )
    check(
        "resolveCoverChoice falls back to collage when picked member is inactive",
        SeriesFolderPolicy.resolveCoverChoice(narutoGroup.copy(coverMangaId = 99L), snapshots, null),
        SeriesFolderPolicy.CoverChoice.Collage(previewMangaIds = listOf(1L, 2L, 3L)),
    )

    // --- counts and continue reading ---
    check("totalUnreadCount sums positive unread counts", SeriesFolderPolicy.totalUnreadCount(snapshots), 11L)
    check("totalDownloadCount sums download counts", SeriesFolderPolicy.totalDownloadCount(snapshots), 3L)
    check("continueReadingMangaId picks first unread in reading order", SeriesFolderPolicy.continueReadingMangaId(snapshots), 2L)
    check(
        "continueReadingMangaId returns null when all caught up",
        SeriesFolderPolicy.continueReadingMangaId(snapshots.map { it.copy(unreadCount = 0L) }),
        null,
    )

    // --- selection and random ---
    check("selectableEntryIds returns ungrouped manga only", SeriesFolderPolicy.selectableEntryIds(folded), listOf(5L, 6L))
    check("randomCandidateIds includes folder members", SeriesFolderPolicy.randomCandidateIds(folded), listOf(5L, 1L, 2L, 3L, 6L))
    check(
        "toggleFolderSelection selects all on partial overlap",
        SeriesFolderPolicy.toggleFolderSelection(setOf(5L, 1L), listOf(1L, 2L, 3L)),
        setOf(5L, 1L, 2L, 3L),
    )
    check(
        "toggleFolderSelection deselects folder only when all selected",
        SeriesFolderPolicy.toggleFolderSelection(setOf(5L, 1L, 2L, 3L), listOf(1L, 2L, 3L)),
        setOf(5L),
    )

    // --- moveItem ---
    check("moveItem shifts element forward", SeriesFolderPolicy.moveItem(listOf("A", "B", "C"), 0, 2), listOf("B", "C", "A"))
    check("moveItem ignores invalid indices", SeriesFolderPolicy.moveItem(listOf("A", "B"), 0, 5), listOf("A", "B"))

    println()
    if (failures > 0) {
        println("SeriesFolderPolicyHarness: $failures failure(s)")
        exitProcess(1)
    }
    println("SeriesFolderPolicyHarness: ALL PASS")
}
