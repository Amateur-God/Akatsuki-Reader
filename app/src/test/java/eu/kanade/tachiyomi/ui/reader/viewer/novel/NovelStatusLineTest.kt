package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NovelStatusLineTest {

    private val allFields = NovelStatusLine.Field.entries.toSet()
    private val page = NovelChapterPage(1, 11)

    @Test
    fun `chapter and page combine like the reference reader`() {
        NovelStatusLine.format(
            fields = setOf(NovelStatusLine.Field.CHAPTER, NovelStatusLine.Field.PAGE),
            time = null,
            progressPct = null,
            chapter = "Chapter 43",
            batteryPct = null,
            chapterPage = page,
        ) shouldBe "Chapter 43 (1/11)"
    }

    @Test
    fun `all fields keep their established order`() {
        NovelStatusLine.format(
            fields = allFields,
            time = "12:34",
            progressPct = 42,
            chapter = "Chapter 43",
            batteryPct = 77,
            chapterPage = page,
            separator = " | ",
        ) shouldBe "12:34 | 42% | Chapter 43 (1/11) | 77%"
    }

    @Test
    fun `page renders alone when chapter is disabled or blank`() {
        NovelStatusLine.format(
            fields = setOf(NovelStatusLine.Field.PAGE),
            time = null,
            progressPct = null,
            chapter = null,
            batteryPct = null,
            chapterPage = page,
        ) shouldBe "1/11"

        NovelStatusLine.format(
            fields = setOf(NovelStatusLine.Field.CHAPTER, NovelStatusLine.Field.PAGE),
            time = null,
            progressPct = null,
            chapter = " ",
            batteryPct = null,
            chapterPage = page,
        ) shouldBe "1/11"
    }

    @Test
    fun `missing page geometry drops only the page value`() {
        NovelStatusLine.format(
            fields = setOf(NovelStatusLine.Field.CHAPTER, NovelStatusLine.Field.PAGE),
            time = null,
            progressPct = null,
            chapter = "Chapter 43",
            batteryPct = null,
            chapterPage = null,
        ) shouldBe "Chapter 43"

        NovelStatusLine.format(
            fields = setOf(NovelStatusLine.Field.PAGE),
            time = null,
            progressPct = null,
            chapter = "Chapter 43",
            batteryPct = null,
            chapterPage = null,
        ) shouldBe ""
    }

    @Test
    fun `chapter without the page field never gains a suffix`() {
        NovelStatusLine.format(
            fields = setOf(NovelStatusLine.Field.CHAPTER),
            time = null,
            progressPct = null,
            chapter = "Chapter 43",
            batteryPct = null,
            chapterPage = page,
        ) shouldBe "Chapter 43"
    }

    @Test
    fun `empty fields and missing values render nothing`() {
        NovelStatusLine.format(
            fields = emptySet(),
            time = "12:34",
            progressPct = 42,
            chapter = "Chapter 43",
            batteryPct = 77,
            chapterPage = page,
        ) shouldBe ""

        NovelStatusLine.format(
            fields = allFields,
            time = null,
            progressPct = null,
            chapter = null,
            batteryPct = null,
            chapterPage = null,
        ) shouldBe ""
    }

    @Test
    fun `page is appended without changing stored field ordinals`() {
        NovelStatusLine.Field.TIME.ordinal shouldBe 0
        NovelStatusLine.Field.PROGRESS.ordinal shouldBe 1
        NovelStatusLine.Field.CHAPTER.ordinal shouldBe 2
        NovelStatusLine.Field.BATTERY.ordinal shouldBe 3
        NovelStatusLine.Field.PAGE.ordinal shouldBe 4

        NovelStatusLine.Field.fromOrdinals(setOf(0, 3, 4, 99)) shouldBe
            setOf(NovelStatusLine.Field.TIME, NovelStatusLine.Field.BATTERY, NovelStatusLine.Field.PAGE)
    }
}
