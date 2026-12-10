package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * The status line's page count, and the obligation to publish it again.
 *
 * The regression this file exists for: the viewer held the measured total from the moment a
 * section laid out, but nothing re-asked for it when the reader switched the **Page count** chip
 * on in the Reading appearance tab — which is exactly the moment the reader asks. So the line
 * stayed blank until the reader happened to scroll, resize, reflow or turn, and "turning on the
 * page count setting displays nuffin" was the report.
 */
@Execution(ExecutionMode.CONCURRENT)
class NovelPageGeometryTest {

    private val empty = emptySet<NovelStatusLine.Field>()
    private val pageOnly = setOf(NovelStatusLine.Field.PAGE)
    private val chapterOnly = setOf(NovelStatusLine.Field.CHAPTER)

    @Test
    fun `paged mode reads the bridge's screen total with the reader's own fraction`() {
        // Paged and double both come from KmkPaged.screens; double needs no formula of its own
        // because the bridge already counts screens of two columns.
        NovelPageGeometry.pageCountOf(
            isPagedMode = true,
            pagedScreens = 11,
            scrollFraction = 0f,
            continuousProbe = null,
        ) shouldBe NovelChapterPage(1, 11)

        NovelPageGeometry.pageCountOf(
            isPagedMode = true,
            pagedScreens = 11,
            scrollFraction = 0.5f,
            continuousProbe = null,
        ) shouldBe NovelChapterPage(6, 11)

        NovelPageGeometry.pageCountOf(
            isPagedMode = true,
            pagedScreens = 11,
            scrollFraction = 1f,
            continuousProbe = null,
        ) shouldBe NovelChapterPage(11, 11)

        NovelPageGeometry.pageCountOf(
            isPagedMode = true,
            pagedScreens = 5,
            scrollFraction = 0.5f,
            continuousProbe = null,
        ) shouldBe NovelChapterPage(3, 5)
    }

    @Test
    fun `a paged document with no measured total shows nothing, not one of one`() {
        // Before the first measurement the field is omitted rather than inventing 1/1.
        NovelPageGeometry.pageCountOf(
            isPagedMode = true,
            pagedScreens = null,
            scrollFraction = 0f,
            continuousProbe = NovelChapterPage(4, 7),
        ) shouldBe null
    }

    @Test
    fun `continuous mode reads the probe's own page geometry`() {
        NovelPageGeometry.pageCountOf(
            isPagedMode = false,
            pagedScreens = 11,
            scrollFraction = 0.5f,
            continuousProbe = NovelChapterPage(6, 11),
        ) shouldBe NovelChapterPage(6, 11)
    }

    @Test
    fun `continuous mode shows nothing before its first probe`() {
        NovelPageGeometry.pageCountOf(
            isPagedMode = false,
            pagedScreens = null,
            scrollFraction = 0.5f,
            continuousProbe = null,
        ) shouldBe null
    }

    @Test
    fun `a single-screen section reads as one of one in both layouts`() {
        NovelPageGeometry.pageCountOf(true, pagedScreens = 1, scrollFraction = 0f, continuousProbe = null) shouldBe
            NovelChapterPage(1, 1)
        NovelPageGeometry.pageCountOf(
            isPagedMode = false,
            pagedScreens = null,
            scrollFraction = 0f,
            continuousProbe = NovelChapterPage(1, 1),
        ) shouldBe NovelChapterPage(1, 1)
    }

    @Test
    fun `a late partial page is reachable in continuous mode`() {
        // `pf` spans the scrollable range, so the last virtual page reports 11/11 rather than
        // stopping one short the way `f` does.
        NovelChapterPage.parseContinuous("""{"i":2,"f":0.9,"pf":1,"n":11}""") shouldBe
            NovelChapterPage(11, 11)
    }

    @Test
    fun `turning the page count on obliges a republish`() {
        NovelPageGeometry.republishOnFieldChange(previous = empty, next = pageOnly) shouldBe true
        NovelPageGeometry.republishOnFieldChange(previous = chapterOnly, next = pageOnly + chapterOnly) shouldBe true
        NovelPageGeometry.republishOnFieldChange(
            previous = chapterOnly + NovelStatusLine.Field.TIME,
            next = chapterOnly + NovelStatusLine.Field.TIME + NovelStatusLine.Field.PAGE,
        ) shouldBe true
    }

    @Test
    fun `turning the page count off publishes no new measurement`() {
        // Nothing new has to be measured when a field nobody can see is switched off; turning it
        // back on measures again. A test named "off stops republish" asserting a republish would
        // assert a measurement nobody reads.
        NovelPageGeometry.republishOnFieldChange(previous = pageOnly, next = empty) shouldBe false
        NovelPageGeometry.republishOnFieldChange(
            previous = pageOnly + chapterOnly,
            next = chapterOnly,
        ) shouldBe false
    }

    @Test
    fun `a change to any other status field does not republish`() {
        NovelPageGeometry.republishOnFieldChange(previous = empty, next = chapterOnly) shouldBe false
        NovelPageGeometry.republishOnFieldChange(
            previous = chapterOnly,
            next = chapterOnly + NovelStatusLine.Field.TIME,
        ) shouldBe false
        NovelPageGeometry.republishOnFieldChange(previous = pageOnly, next = pageOnly) shouldBe false
        NovelPageGeometry.republishOnFieldChange(previous = empty, next = empty) shouldBe false
        // The chip was already on; nothing new was asked for.
        NovelPageGeometry.republishOnFieldChange(previous = pageOnly, next = pageOnly + chapterOnly) shouldBe false
    }

    @Test
    fun `the page field is wanted only while the chip is on`() {
        NovelPageGeometry.pageCountEnabled(pageOnly) shouldBe true
        NovelPageGeometry.pageCountEnabled(empty) shouldBe false
        NovelPageGeometry.pageCountEnabled(chapterOnly) shouldBe false
    }

    @Test
    fun `a continuous document is republished by a one-shot publish and a paged one by its bridge`() {
        // The settled reporter registers its listeners once and answers nothing to a second
        // evaluation, so re-asking it is not a way to ask again.
        NovelPageGeometry.republishFor(isPagedMode = false) shouldBe
            NovelPageGeometry.Republish.PUBLISH
        NovelPageGeometry.republishFor(isPagedMode = true) shouldBe
            NovelPageGeometry.Republish.PAGED_SETUP
    }

    @Test
    fun `the continuous republish reuses the probe's own measurement and carries the epoch`() {
        val script = NovelContinuous.PUBLISH_CHAPTER_PAGE

        script shouldContain "measureChapterPage()"
        script shouldContain "page.pf"
        script shouldContain "page.n"
        // Epoch-guarded on the document side, so a reply belonging to a section the reader has
        // left is dropped rather than publishing a page total for the wrong document.
        script shouldContain "window.KmkEpoch"
        // It must not install anything: the settled reporter already owns the listeners.
        script shouldContain "window.KmkChapterPage"
        script.contains("addEventListener") shouldBe false
        script.contains("MutationObserver") shouldBe false
    }

    @Test
    fun `the republish answers zero when the section has not laid out`() {
        // A section that has not measured is not a section with no pages.
        NovelContinuous.PUBLISH_CHAPTER_PAGE shouldContain "return 0;"
    }

    @Test
    fun `the status line renders the republished count beside the chapter name`() {
        NovelStatusLine.format(
            fields = pageOnly + chapterOnly,
            time = null,
            progressPct = null,
            chapter = "Chapter 43",
            batteryPct = null,
            chapterPage = NovelChapterPage(5, 11),
        ) shouldBe "Chapter 43 (5/11)"

        NovelStatusLine.format(
            fields = pageOnly,
            time = null,
            progressPct = null,
            chapter = "Chapter 43",
            batteryPct = null,
            chapterPage = NovelChapterPage(5, 11),
        ) shouldBe "5/11"
    }
}
