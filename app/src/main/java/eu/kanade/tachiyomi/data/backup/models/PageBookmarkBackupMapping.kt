package eu.kanade.tachiyomi.data.backup.models

import tachiyomi.domain.pagebookmark.model.PageBookmark

// KMK -->
/** One restored page target after backup chapter URL has been resolved inside its enclosing manga. */
data class PageBookmarkRestoreTarget(
    val chapterId: Long,
    val pageIndex: Int,
)

/** Pure key mapping shared by page-bookmark backup creation and restore. */
object PageBookmarkBackupMapping {
    fun backup(
        bookmarks: List<PageBookmark>,
        chapterUrlsById: Map<Long, String>,
    ): List<BackupPageBookmark> = bookmarks.mapNotNull { bookmark ->
        val chapterUrl = chapterUrlsById[bookmark.chapterId] ?: return@mapNotNull null
        BackupPageBookmark(chapterUrl = chapterUrl, pageIndex = bookmark.pageIndex)
    }

    fun restoreTargets(
        backups: List<BackupPageBookmark>,
        chapterIdsByUrl: Map<String, Long>,
    ): List<PageBookmarkRestoreTarget> = backups.mapNotNull { backup ->
        if (backup.pageIndex < 0) return@mapNotNull null
        val chapterId = chapterIdsByUrl[backup.chapterUrl] ?: return@mapNotNull null
        PageBookmarkRestoreTarget(chapterId = chapterId, pageIndex = backup.pageIndex)
    }
}
// KMK <--
