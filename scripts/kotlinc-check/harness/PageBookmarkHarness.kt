import eu.kanade.tachiyomi.data.backup.models.BackupPageBookmark
import eu.kanade.tachiyomi.data.backup.models.PageBookmarkBackupMapping
import eu.kanade.tachiyomi.data.backup.models.PageBookmarkRestoreTarget
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.PageBookmarkSelection
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import tachiyomi.domain.pagebookmark.model.PageBookmark

fun check(condition: Boolean, message: String) {
    if (!condition) error(message)
}

private fun page(index: Int, chapter: ReaderChapter): ReaderPage =
    ReaderPage(index = index, url = "page/$index").also { it.chapter = chapter }

fun main() {
    val firstPage = PageBookmark(mangaId = 7L, chapterId = 42L, pageIndex = 0)
    check(firstPage.mangaId == 7L, "manga identity")
    check(firstPage.chapterId == 42L, "chapter identity")
    check(firstPage.pageIndex == 0, "zero-based source page identity")
    check(firstPage != PageBookmark(mangaId = 7L, chapterId = 42L, pageIndex = 1), "different pages are distinct")
    check(firstPage != PageBookmark(mangaId = 7L, chapterId = 43L, pageIndex = 0), "different chapters are distinct")
    check(firstPage != PageBookmark(mangaId = 8L, chapterId = 42L, pageIndex = 0), "different manga are distinct")

    listOf<() -> Unit>(
        { PageBookmark(mangaId = 0L, chapterId = 1L, pageIndex = 0) },
        { PageBookmark(mangaId = 1L, chapterId = 0L, pageIndex = 0) },
        { PageBookmark(mangaId = 1L, chapterId = 1L, pageIndex = -1) },
    ).forEach { attempt ->
        val failed = runCatching(attempt).isFailure
        check(failed, "invalid identity rejected")
    }

    val chapter = ReaderChapter()
    val sourcePage = page(index = 4, chapter = chapter)
    val insertedPage = InsertPage(sourcePage)
    check(PageBookmarkSelection.sourcePage(sourcePage) === sourcePage, "ordinary pages keep their identity")
    check(PageBookmarkSelection.sourcePage(insertedPage) === sourcePage, "inserted pages normalize to their source page")

    val renderedPositionZero = page(index = 7, chapter = chapter)
    val pages = listOf(renderedPositionZero, insertedPage, sourcePage)
    check(
        PageBookmarkSelection.selectSourcePageTarget(pages, sourcePageIndex = 4) === sourcePage,
        "resume selects the original source page rather than an earlier inserted segment or rendered position",
    )
    check(
        PageBookmarkSelection.selectSourcePageTarget(listOf(renderedPositionZero, insertedPage), sourcePageIndex = 4) === insertedPage,
        "resume falls back to the inserted segment when only that representation remains",
    )
    check(
        PageBookmarkSelection.selectSourcePageTarget(pages, sourcePageIndex = 7) === renderedPositionZero,
        "resume uses the source index, not the rendered list position",
    )
    check(PageBookmarkSelection.selectSourcePageTarget(pages, sourcePageIndex = -1) == null, "negative resume targets are rejected")
    check(PageBookmarkSelection.selectSourcePageTarget(pages, sourcePageIndex = 99) == null, "stale resume targets safely no-op")

    val bookmarks = listOf(
        firstPage,
        PageBookmark(mangaId = 7L, chapterId = 43L, pageIndex = 5),
        PageBookmark(mangaId = 7L, chapterId = 99L, pageIndex = 8),
    )
    val chapterUrlsById = mapOf(42L to "chapter/first", 43L to "chapter/second")
    val backups = PageBookmarkBackupMapping.backup(bookmarks, chapterUrlsById)
    check(
        backups.map { it.chapterUrl to it.pageIndex } == listOf("chapter/first" to 0, "chapter/second" to 5),
        "backup uses stable chapter URLs and zero-based source pages; unresolved local chapters are skipped",
    )

    val restored = PageBookmarkBackupMapping.restoreTargets(
        backups = backups + BackupPageBookmark(chapterUrl = "chapter/missing", pageIndex = 2) +
            BackupPageBookmark(chapterUrl = "chapter/first", pageIndex = -1),
        chapterIdsByUrl = mapOf("chapter/first" to 142L, "chapter/second" to 143L),
    )
    check(
        restored == listOf(
            PageBookmarkRestoreTarget(chapterId = 142L, pageIndex = 0),
            PageBookmarkRestoreTarget(chapterId = 143L, pageIndex = 5),
        ),
        "restore rebinds URLs to restored chapter ids and skips unknown or negative targets",
    )

    val roundTrip = PageBookmarkBackupMapping.restoreTargets(
        backups = backups,
        chapterIdsByUrl = mapOf("chapter/first" to 42L, "chapter/second" to 43L),
    )
    check(
        roundTrip == bookmarks.take(2).map { PageBookmarkRestoreTarget(it.chapterId, it.pageIndex) },
        "backup/restore mapping round-trips every resolvable page identity",
    )

    println("ok: page bookmark identity, inserted-page normalization, source-page resume targets, and backup/restore mapping")
}
