package eu.kanade.tachiyomi.ui.reader

import eu.kanade.tachiyomi.ui.reader.model.ReaderPage

open class ReaderActivity {
    data class Progress(val chapterId: Long?, val pageIndex: Int, val totalPages: Int)

    val selections = mutableListOf<ReaderPage>()
    var progress: Progress? = null
        private set
    var isScrollingThroughPages: Boolean = false

    open fun onPageSelected(page: ReaderPage, hasExtraPage: Boolean = false) {
        selections += page
        progress = Progress(
            chapterId = page.chapter.chapter.id,
            pageIndex = page.index,
            totalPages = page.chapter.pages?.size ?: -1,
        )
    }

    open fun showMenu() = Unit

    open fun hideMenu() = Unit
}
