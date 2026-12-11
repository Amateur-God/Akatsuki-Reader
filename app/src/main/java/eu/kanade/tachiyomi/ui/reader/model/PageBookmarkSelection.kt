package eu.kanade.tachiyomi.ui.reader.model

// KMK -->
/** Source-page selection shared by page-bookmark identity and opening saved pages. */
object PageBookmarkSelection {
    /** A synthetic inserted segment belongs to the original source page it was split from. */
    fun sourcePage(page: ReaderPage): ReaderPage = (page as? InsertPage)?.parent ?: page

    /**
     * Finds a rendered page by its original source-page index, never by rendered list position.
     * Original source pages win over inserted segments sharing the same source index.
     */
    fun selectSourcePageTarget(pages: List<ReaderPage>, sourcePageIndex: Int): ReaderPage? {
        if (sourcePageIndex < 0) return null
        return pages.firstOrNull { it !is InsertPage && it.index == sourcePageIndex }
            ?: pages.firstOrNull { it.index == sourcePageIndex }
    }

    /**
     * The chapter bookmark after toggling one of its page bookmarks. Adding a page bookmark
     * implies the chapter, so the chapter list and the Bookmarked filter surface it; removing
     * one never clears a chapter bookmark the reader set on purpose.
     */
    fun chapterBookmarkAfterPageToggle(chapterBookmarked: Boolean, pageBookmarkAdded: Boolean): Boolean =
        chapterBookmarked || pageBookmarkAdded
}
// KMK <--
