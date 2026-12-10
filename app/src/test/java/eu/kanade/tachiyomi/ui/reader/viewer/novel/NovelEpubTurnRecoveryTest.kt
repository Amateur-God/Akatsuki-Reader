package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * Issues #125 and #127, at the two seams the reader's taps and its status line actually read.
 *
 * Both files existed as partial edits when this session started; these tests pin what those edits
 * must not lose, and fail on the shipped (2.0.3) behaviour they were written to correct.
 *
 * ### #125 — a paged tap or fling must never be a silent no-op
 *
 * The report was "epub, to turn the page, its broken", on both a tap and a swipe. The chain is:
 * `onPageFinished` runs `KmkPaged.setup(columns)`; if the WebView has no size yet, `measure()`
 * answers `false` and the bridge stays not-ready; every later `turn()` then answers `null`. The
 * viewer's turn branch used to read that `null` as *nothing at all* — no page, no document turn,
 * no log — and it never recovered, because the bridge registered its resize and font listeners
 * only *after* a measurement had already succeeded. One failed measurement therefore killed every
 * tap and every fling for the life of the document.
 *
 * What has to hold: the recovery listeners exist before the first measurement is attempted, the
 * turn script is the single path both gestures reach, and the host's verdict on an unanswered turn
 * is `Reboot` rather than silence.
 *
 * ### #127 — enabling the Page count field must ask the document for its geometry
 *
 * "Go to reading appearances and turn on page count → nuffin." The viewer held the measured total
 * from the moment a section laid out, but nothing re-asked for it when the reader switched the
 * field on — which is exactly the moment the reader asks. The count only appears if the switch
 * triggers a republish, and the republish has to share the probe's measurement and install nothing.
 */
@Execution(ExecutionMode.CONCURRENT)
class NovelEpubTurnRecoveryTest {

    private fun moved(screen: Int, screens: Int) = """{"m":1,"p":$screen,"n":$screens,"s":0,"b":0}"""
    private fun atEdge(screen: Int, screens: Int) = """{"m":0,"p":$screen,"n":$screens,"s":0,"b":0}"""

    // ------------------------------------------------------------------ #125: the bridge can recover

    @Test
    fun `the bridge registers its recovery listeners before its first measurement`() {
        // The reported bug's document-side half. An early `measure()` used to leave the bridge
        // permanently dead, because the only thing that could recover it — a resize or a late
        // font — was registered on the far side of a measurement that had already succeeded.
        val bridge = NovelPageLayout.PAGED_BRIDGE_SCRIPT
        bridge shouldContain "window.addEventListener('resize', resettle)"
        bridge shouldContain "document.fonts.ready.then(function () { resettle(); }"
        (bridge.indexOf("addEventListener('resize', resettle)") < bridge.indexOf("self.setup = function")) shouldBe true
    }

    @Test
    fun `a measurement that cannot succeed leaves the bridge unready rather than half-sized`() {
        // `ready` is set by a successful measurement, not by a setup that happened to get that
        // far: a bridge that never sized its column box must answer `null` to a turn rather than
        // reporting a movement against geometry nobody measured.
        val bridge = NovelPageLayout.PAGED_BRIDGE_SCRIPT
        bridge shouldContain "self.ready = true;"
        (bridge.indexOf("self.ready = true;") > bridge.indexOf("self.scroller = scrollerFor(b)")) shouldBe true
        // And the recovery path refuses to mark it ready either.
        bridge shouldContain "if (!measure()) return null;"
    }

    @Test
    fun `a turn the bridge cannot answer is a refusal, not a silent null`() {
        bridgeAnswersNullWithoutGeometry()
        NovelPageLayout.turnScript(1) shouldContain "window.KmkPaged.turn(1)"
        NovelPageLayout.turnScript(-1) shouldContain "window.KmkPaged.turn(-1)"
    }

    @Test
    fun `one recovery path covers the first setup and every re-setup`() {
        // Two arithmetic paths diverge; the recovery re-runs the same idempotent setup the first
        // load used, so a re-measure cannot land somewhere the original would not have.
        val bridge = NovelPageLayout.PAGED_BRIDGE_SCRIPT
        bridge.contains("if (!self.ready) {") shouldBe false
        bridge shouldContain "self.columns = (columns === 2) ? 2 : 1;"
        bridge shouldContain "var f = self.fraction();"
    }

    @Test
    fun `every re-measurement publishes its total so the status line cannot go stale`() {
        val bridge = NovelPageLayout.PAGED_BRIDGE_SCRIPT
        bridge shouldContain "window.KmkChapterPage.onPaged(window.KmkEpoch || 0, self.screens)"
    }

    // ------------------------------------------------------------------ #125: the host's verdict

    @Test
    fun `an unanswered turn recovers the bridge instead of swallowing the gesture`() {
        // The host-side half of the same bug: `null` used to end the turn branch with no action.
        NovelTurnPolicy.pagedTurnVerdict("null") shouldBe NovelTurnPolicy.Verdict.Reboot
        NovelTurnPolicy.pagedTurnVerdict(null) shouldBe NovelTurnPolicy.Verdict.Reboot
        NovelTurnPolicy.pagedTurnVerdict("   ") shouldBe NovelTurnPolicy.Verdict.Reboot
        NovelTurnPolicy.pagedTurnVerdict("SyntaxError") shouldBe NovelTurnPolicy.Verdict.Reboot
    }

    @Test
    fun `a malformed turn reply recovers rather than skipping a section`() {
        NovelTurnPolicy.pagedTurnVerdict("""{"m":1,"p":"x","n":11}""") shouldBe NovelTurnPolicy.Verdict.Reboot
        NovelTurnPolicy.pagedTurnVerdict("""{"m":1,"p":3}""") shouldBe NovelTurnPolicy.Verdict.Reboot
        NovelTurnPolicy.pagedTurnVerdict("{}") shouldBe NovelTurnPolicy.Verdict.Reboot
    }

    @Test
    fun `a turn at either edge still turns the document`() {
        // `m:0` is the document-edge verdict, unchanged by the recovery: the reader moves on to
        // the next section rather than being stuck against a wall.
        NovelTurnPolicy.pagedTurnVerdict(atEdge(10, 11)) shouldBe NovelTurnPolicy.Verdict.Document
        NovelTurnPolicy.pagedTurnVerdict(atEdge(0, 11)) shouldBe NovelTurnPolicy.Verdict.Document
        NovelTurnPolicy.pagedTurnVerdict(atEdge(0, 1)) shouldBe NovelTurnPolicy.Verdict.Document
    }

    @Test
    fun `a turn that moved is a page turn carrying the document's own progress`() {
        val page = NovelTurnPolicy.pagedTurnVerdict(moved(3, 11)) as NovelTurnPolicy.Verdict.Page
        page.turn.moved shouldBe true
        page.turn.screen shouldBe 3
        page.turn.screens shouldBe 11
        // The same NovelChapterPage the status line renders.
        NovelChapterPage.fromFraction(page.turn.fraction, page.turn.screens) shouldBe NovelChapterPage(4, 11)
    }

    @Test
    fun `the verdict never depends on which way the reader is going`() {
        // The tap zone and the fling mapping resolve the direction; a verdict that read it could
        // disagree with itself between the two halves of one gesture.
        NovelTurnPolicy.pagedTurnVerdict(atEdge(10, 11)) shouldBe
            NovelTurnPolicy.pagedTurnVerdict(atEdge(0, 11))
        NovelTurnPolicy.pagedTurnVerdict("null") shouldBe NovelTurnPolicy.pagedTurnVerdict(null)
    }

    // ------------------------------------------------------------------ #127: the chip's obligation

    @Test
    fun `enabling the page count obliges exactly one republish`() {
        val page: NovelStatusLine.Field = NovelStatusLine.Field.PAGE
        NovelPageGeometry.republishOnFieldChange(emptySet<NovelStatusLine.Field>(), setOf<NovelStatusLine.Field>(page)) shouldBe true
        NovelPageGeometry.republishOnFieldChange(setOf<NovelStatusLine.Field>(NovelStatusLine.Field.CHAPTER), setOf<NovelStatusLine.Field>(NovelStatusLine.Field.CHAPTER, page)) shouldBe true
    }

    @Test
    fun `turning the page count off asks for no new measurement`() {
        val page: NovelStatusLine.Field = NovelStatusLine.Field.PAGE
        NovelPageGeometry.republishOnFieldChange(setOf<NovelStatusLine.Field>(page), emptySet<NovelStatusLine.Field>()) shouldBe false
        NovelPageGeometry.republishOnFieldChange(
            setOf<NovelStatusLine.Field>(page, NovelStatusLine.Field.CHAPTER),
            setOf<NovelStatusLine.Field>(NovelStatusLine.Field.CHAPTER),
        ) shouldBe false
    }

    @Test
    fun `no other field change republishes`() {
        val page: NovelStatusLine.Field = NovelStatusLine.Field.PAGE
        NovelPageGeometry.republishOnFieldChange(emptySet<NovelStatusLine.Field>(), setOf<NovelStatusLine.Field>(NovelStatusLine.Field.CHAPTER)) shouldBe false
        NovelPageGeometry.republishOnFieldChange(
            setOf<NovelStatusLine.Field>(NovelStatusLine.Field.CHAPTER),
            setOf<NovelStatusLine.Field>(NovelStatusLine.Field.CHAPTER, NovelStatusLine.Field.TIME),
        ) shouldBe false
        // Already on: nothing new was asked for.
        NovelPageGeometry.republishOnFieldChange(setOf<NovelStatusLine.Field>(page), setOf<NovelStatusLine.Field>(page, NovelStatusLine.Field.TIME)) shouldBe false
        NovelPageGeometry.republishOnFieldChange(setOf<NovelStatusLine.Field>(page), setOf<NovelStatusLine.Field>(page)) shouldBe false
        NovelPageGeometry.republishOnFieldChange(emptySet<NovelStatusLine.Field>(), emptySet<NovelStatusLine.Field>()) shouldBe false
    }

    @Test
    fun `a continuous document is republished by a one-shot publish and a paged one by its bridge`() {
        NovelPageGeometry.republishFor(isPagedMode = false) shouldBe NovelPageGeometry.Republish.PUBLISH
        NovelPageGeometry.republishFor(isPagedMode = true) shouldBe NovelPageGeometry.Republish.PAGED_SETUP
    }

    @Test
    fun `the one-shot republish shares the probe's measurement and installs nothing`() {
        val script = NovelContinuous.PUBLISH_CHAPTER_PAGE
        script shouldContain "measureChapterPage()"
        script shouldContain "page.pf"
        script shouldContain "page.n"
        // Epoch-guarded, so a reply belonging to a section the reader has left is dropped.
        script shouldContain "window.KmkEpoch"
        // And it installs no listeners: the settled reporter already owns them.
        script.contains("addEventListener") shouldBe false
        script.contains("MutationObserver") shouldBe false
    }

    @Test
    fun `the one-shot republish answers zero rather than inventing a total`() {
        NovelContinuous.PUBLISH_CHAPTER_PAGE shouldContain "if (!page) return 0;"
        NovelContinuous.PUBLISH_CHAPTER_PAGE shouldContain "if (!window.KmkChapterPage) return 0;"
    }

    // ------------------------------------------------------------------ #127: the value boundaries

    @Test
    fun `a paged document with no measured total shows nothing, not one of one`() {
        NovelPageGeometry.pageCountOf(
            isPagedMode = true,
            pagedScreens = null,
            scrollFraction = 0f,
            continuousProbe = NovelChapterPage(4, 7),
        ) shouldBe null
        NovelPageGeometry.pageCountOf(
            isPagedMode = false,
            pagedScreens = 11,
            scrollFraction = 0.5f,
            continuousProbe = null,
        ) shouldBe null
    }

    @Test
    fun `a paged turn's own reply renders the same page the status line shows`() {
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
    }

    @Test
    fun `a single-screen section reads as one of one in either layout`() {
        NovelPageGeometry.pageCountOf(
            isPagedMode = true,
            pagedScreens = 1,
            scrollFraction = 0f,
            continuousProbe = null,
        ) shouldBe NovelChapterPage(1, 1)
        NovelPageGeometry.pageCountOf(
            isPagedMode = false,
            pagedScreens = null,
            scrollFraction = 0f,
            continuousProbe = NovelChapterPage(1, 1),
        ) shouldBe NovelChapterPage(1, 1)
    }

    @Test
    fun `a partial last page is reachable rather than stopping one short`() {
        // `pf` spans the scrollable range, so the final virtual page reports itself.
        NovelChapterPage.parseContinuous("""{"i":2,"f":0.9,"pf":1,"n":11}""") shouldBe NovelChapterPage(11, 11)
        NovelChapterPage.parseContinuous("""{"i":2,"f":0.5,"pf":0.5,"n":11}""") shouldBe NovelChapterPage(6, 11)
        NovelChapterPage.parseContinuous("""{"i":2,"f":1,"pf":0,"n":1}""") shouldBe NovelChapterPage(1, 1)
    }

    @Test
    fun `unmeasured continuous geometry renders nothing rather than one of one`() {
        NovelChapterPage.parseContinuous(null) shouldBe null
        NovelChapterPage.parseContinuous("null") shouldBe null
        NovelChapterPage.parseContinuous("""{"i":2,"f":0.5,"n":11}""") shouldBe null
        NovelChapterPage.parseContinuous("""{"i":2,"f":0.5,"pf":0.5}""") shouldBe null
    }

    @Test
    fun `the status line renders the republished count beside the chapter name`() {
        NovelStatusLine.format(
            fields = setOf<NovelStatusLine.Field>(NovelStatusLine.Field.PAGE, NovelStatusLine.Field.CHAPTER),
            time = null,
            progressPct = null,
            chapter = "Chapter 43",
            batteryPct = null,
            chapterPage = NovelChapterPage(5, 11),
        ) shouldBe "Chapter 43 (5/11)"

        NovelStatusLine.format(
            fields = setOf<NovelStatusLine.Field>(NovelStatusLine.Field.PAGE),
            time = null,
            progressPct = null,
            chapter = "Chapter 43",
            batteryPct = null,
            chapterPage = NovelChapterPage(5, 11),
        ) shouldBe "5/11"

        NovelStatusLine.format(
            fields = setOf<NovelStatusLine.Field>(NovelStatusLine.Field.PAGE, NovelStatusLine.Field.CHAPTER),
            time = null,
            progressPct = null,
            chapter = "Chapter 43",
            batteryPct = null,
            chapterPage = null,
        ) shouldBe "Chapter 43"
    }

    // ------------------------------------------------------------------ the settled reporter

    @Test
    fun `settled page geometry re-publishes after every reflow that renumbers pages`() {
        val script = NovelContinuous.PAGE_STATUS_SCRIPT
        script shouldContain "addEventListener('resize', report)"
        script shouldContain "document.fonts.ready.then(report, report)"
        script shouldContain "document.images[i].decode()"
        script shouldContain "KmkChapterPage.onContinuous"
    }

    @Test
    fun `the settled reporter reports before and after the document's lifecycle`() {
        // A warm engine can reach `complete` before the segment marker is inserted, which is why
        // the settled reporter observes the first insertion as well as the lifecycle events.
        val script = NovelContinuous.PAGE_STATUS_SCRIPT
        script shouldContain "if (document.readyState !== 'loading')"
        script shouldContain "new MutationObserver"
        script shouldContain "segmentObserver.disconnect();"
    }

    @Test
    fun `growth scripts install no observer of their own`() {
        NovelContinuous.appendScript(html = "x", position = 1, url = "x").contains("MutationObserver") shouldBe false
        NovelContinuous.trimScript(position = 1, compensate = false).contains("MutationObserver") shouldBe false
    }
}

/** The bridge's own refusal, asserted as the shape the host sees it in. */
private fun bridgeAnswersNullWithoutGeometry() {
    val bridge = NovelPageLayout.PAGED_BRIDGE_SCRIPT
    bridge shouldContain "if (!self.ready) return null;"
}
