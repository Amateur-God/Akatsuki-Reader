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
}
// KMK <--
