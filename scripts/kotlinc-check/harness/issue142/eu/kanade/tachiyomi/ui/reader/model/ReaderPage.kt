package eu.kanade.tachiyomi.ui.reader.model

open class ReaderPage(val index: Int) {
    lateinit var chapter: ReaderChapter
}

data class ChapterKey(val id: Long?)

class ReaderChapter(id: Long, pageCount: Int) {
    val chapter = ChapterKey(id)
    val pages: List<ReaderPage>? = List(pageCount) { index ->
        ReaderPage(index).also { it.chapter = this }
    }
}
