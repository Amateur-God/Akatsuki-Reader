package eu.kanade.tachiyomi.ui.reader.model

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.util.IdentityHashMap

@Execution(ExecutionMode.CONCURRENT)
class ReaderChapterPageIndexTest {

    private fun page(index: Int) = ReaderPage(index)

    private fun positions(pages: List<ReaderPage>): IdentityHashMap<ReaderPage, Int> =
        IdentityHashMap<ReaderPage, Int>(pageIndexCapacity(pages.size)).also {
            buildPageIndexes(pages, it)
        }

    @Test
    fun `positions follow the list and object identity`() {
        val pages = listOf(page(10), page(20), page(30))
        val positions = positions(pages)
        positions[pages[0]] shouldBe 0
        positions[pages[1]] shouldBe 1
        positions[pages[2]] shouldBe 2
        positions[page(20)].shouldBeNull()
    }

    @Test
    fun `source page indexes stay dense without a decoder-specific split model`() {
        val pages = List(100) { page(it) }
        val positions = positions(pages)
        pages.forEachIndexed { index, readerPage ->
            readerPage.index shouldBe index
            positions[readerPage] shouldBe index
        }
    }

    @Test
    fun `capacity is always positive so an empty list cannot fail the map constructor`() {
        pageIndexCapacity(0) shouldBe 2
        pageIndexCapacity(-5) shouldBe 2
        pageIndexCapacity(1) shouldBe 2
        pageIndexCapacity(100) shouldBe 200
    }

    @Test
    fun `saved and displayed positions use the live list`() {
        val chapter = ReaderChapter(tachiyomi.domain.chapter.model.Chapter.create())
        val pages = listOf(page(10), page(20), page(30))
        pages.forEach { it.chapter = chapter }
        chapter.replacePages(pages)

        chapter.savedIndexOf(pages[2]) shouldBe 2
        chapter.displayNumber(pages[2]) shouldBe 3
    }

    @Test
    fun `an unlisted page falls back to its source index`() {
        val chapter = ReaderChapter(tachiyomi.domain.chapter.model.Chapter.create())
        val unlisted = page(7).apply { this.chapter = chapter }
        chapter.replacePages(listOf(page(0).apply { this.chapter = chapter }))

        chapter.positionOf(unlisted) shouldBe -1
        chapter.savedIndexOf(unlisted) shouldBe 7
        chapter.displayNumber(unlisted) shouldBe 8
    }

    @Test
    fun `replacing a list publishes positions for that exact list`() {
        val chapter = ReaderChapter(tachiyomi.domain.chapter.model.Chapter.create())
        val oldPage = page(0).apply { this.chapter = chapter }
        chapter.replacePages(listOf(oldPage))
        val newPage = page(0).apply { this.chapter = chapter }
        chapter.replacePages(listOf(newPage))

        chapter.positionOf(oldPage) shouldBe -1
        chapter.positionOf(newPage) shouldBe 0
    }
}
