package eu.kanade.tachiyomi.akatsuki.progress

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.domain.chapter.model.Chapter

/** Akatsuki: progress carried over between copies of a series. */
@Execution(ExecutionMode.CONCURRENT)
class ReadingProgressTest {

    private fun chapter(number: Double, read: Boolean = false, id: Long = 0, page: Long = 0) =
        Chapter.create().copy(id = id, chapterNumber = number, read = read, lastPageRead = page)

    private fun chapters(vararg numbers: Int, readTo: Int = 0) = numbers.map { chapter(it.toDouble(), it <= readTo) }

    private fun marked(current: List<Chapter>, old: List<Chapter>) =
        ReadingProgress.chaptersToMarkRead(current, old).map { it.chapterNumber }

    @Test
    fun `chapters read in the old copy are marked`() {
        marked(chapters(1, 2, 3, 4), chapters(1, 2, 3, 4, readTo = 3)) shouldContainExactly listOf(1.0, 2.0, 3.0)
    }

    @Test
    fun `every scanlator's copy of an unread chapter is marked`() {
        marked(chapters(1, 1, 2, 2), chapters(1, 2, readTo = 1)) shouldContainExactly listOf(1.0, 1.0)
    }

    @Test
    fun `a chapter read from another scanlator is left alone`() {
        val current = listOf(chapter(1.0, read = true), chapter(1.0))
        marked(current, chapters(1, readTo = 1)).shouldBeEmpty()
    }

    @Test
    fun `nothing is marked when the library copy is further`() {
        marked(chapters(1, 2, 3, 4, readTo = 3), chapters(1, 2, 3, readTo = 2)).shouldBeEmpty()
    }

    @Test
    fun `numbers the old copy never had are marked only between the two positions`() {
        val current = listOf(
            chapter(1.0, read = true),
            chapter(0.5),
            chapter(2.0),
            chapter(2.5),
            chapter(3.0),
            chapter(3.5),
        )
        // 0.5 was already skipped here, 2.5 is new on this source, 3.5 is past what was read
        marked(current, chapters(1, 2, 3, readTo = 3)) shouldContainExactly listOf(2.0, 2.5, 3.0)
    }

    @Test
    fun `a chapter the old copy left unread stays unread`() {
        val old = listOf(chapter(1.0, read = true), chapter(2.0), chapter(3.0, read = true))
        marked(chapters(1, 2, 3), old) shouldContainExactly listOf(1.0, 3.0)
    }

    @Test
    fun `a decimal number restored from a backup matches a fresh one`() {
        fun restored(number: Double, read: Boolean) = chapter(number.toFloat().toDouble(), read)
        val old = listOf(restored(10.1, read = true), restored(10.2, read = false), restored(11.0, read = true))

        // 10.1 was skipped here although 12 is read; 10.2 was left unread in the old copy
        marked(listOf(chapter(10.1), chapter(10.2), chapter(12.0, read = true)), old) shouldContainExactly listOf(10.1)
        ReadingProgress.furthest(old, 1010)?.read shouldBe true
    }

    @Test
    fun `chapters without a number are never matched`() {
        marked(listOf(chapter(-1.0)), listOf(chapter(-1.0, read = true), chapter(5.0, read = true))).shouldBeEmpty()
        marked(chapters(1), listOf(chapter(-1.0, read = true))).shouldBeEmpty()
    }

    @Test
    fun `of several copies of a chapter the read one counts, then the furthest`() {
        val copies = listOf(chapter(1.0, id = 1), chapter(1.0, id = 2, page = 9), chapter(1.0, read = true, id = 3))
        ReadingProgress.furthest(copies, 100)?.id shouldBe 3
        ReadingProgress.furthest(copies.dropLast(1), 100)?.id shouldBe 2
        ReadingProgress.furthest(copies, 200) shouldBe null
    }
}
