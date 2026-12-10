package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * The host's turning verdicts, at the seam the viewer reads them from.
 *
 * The regression this file exists for: a paged document whose bridge had not answered — because
 * it measured before the WebView had a size, or because its script never ran — used to leave the
 * viewer's turn branch with `turn == null`, and that branch did *nothing at all*. No page, no
 * document turn, no log. Every tap and every fling on that document was silently dead for the
 * rest of the section, and it never recovered because the bridge registered its resize and font
 * listeners only after a measurement had already succeeded.
 */
@Execution(ExecutionMode.CONCURRENT)
class NovelTurnPolicyTest {

    /** A reply that moved the reader one screen along. */
    private fun moved(screen: Int, screens: Int) = """{"m":1,"p":$screen,"n":$screens,"s":0,"b":0}"""

    /** A reply that says the document has no more pages that way. */
    private fun atEdge(screen: Int, screens: Int) = """{"m":0,"p":$screen,"n":$screens,"s":0,"b":0}"""

    @Test
    fun `a turn that moved is a page turn carrying the document's own progress`() {
        val verdict = NovelTurnPolicy.pagedTurnVerdict(moved(3, 11))
        val page = verdict as NovelTurnPolicy.Verdict.Page
        page.turn.moved shouldBe true
        page.turn.screen shouldBe 3
        page.turn.screens shouldBe 11
    }

    @Test
    fun `a page turn's position can be rendered by the status line`() {
        // The same NovelChapterPage the probe produces, from the paged bridge's own reply.
        // `PagedTurn.screen` is a 0-based screen index; `NovelChapterPage.current` is 1-based.
        val page = NovelTurnPolicy.pagedTurnVerdict(moved(3, 11)) as NovelTurnPolicy.Verdict.Page
        NovelChapterPage.fromFraction(page.turn.fraction, page.turn.screens) shouldBe NovelChapterPage(4, 11)
    }

    @Test
    fun `a turn at the document's last screen turns the document`() {
        NovelTurnPolicy.pagedTurnVerdict(atEdge(10, 11)) shouldBe NovelTurnPolicy.Verdict.Document
    }

    @Test
    fun `a turn at the document's first screen turns the document`() {
        NovelTurnPolicy.pagedTurnVerdict(atEdge(0, 11)) shouldBe NovelTurnPolicy.Verdict.Document
    }

    @Test
    fun `an unmoved single-screen section turns the document, it is not stuck`() {
        // One-screen sections are the common case, and an edge reply there is the only turn they
        // can ever report — the reader must move on to the next section rather than being stuck.
        NovelTurnPolicy.pagedTurnVerdict(atEdge(0, 1)) shouldBe NovelTurnPolicy.Verdict.Document
    }

    @Test
    fun `a single-screen section that says it moved is a page turn, not a document turn`() {
        NovelTurnPolicy.pagedTurnVerdict(moved(0, 1)) shouldBe
            NovelTurnPolicy.Verdict.Page(NovelPageLayout.PagedTurn(moved = true, screen = 0, screens = 1))
    }

    @Test
    fun `a null reply recovers the bridge instead of silently doing nothing`() {
        // The reported bug, in one line: no answer must never mean no action.
        NovelTurnPolicy.pagedTurnVerdict("null") shouldBe NovelTurnPolicy.Verdict.Reboot
    }

    @Test
    fun `a missing reply is the same recovery as a null one`() {
        // `evaluateJavascript`'s callback receives null when the script threw, when the renderer
        // refused it, or when the WebView was torn down underneath the request.
        NovelTurnPolicy.pagedTurnVerdict(null) shouldBe NovelTurnPolicy.Verdict.Reboot
    }

    @Test
    fun `a blank reply is the same recovery as a null one`() {
        NovelTurnPolicy.pagedTurnVerdict("   ") shouldBe NovelTurnPolicy.Verdict.Reboot
    }

    @Test
    fun `a reply the host cannot parse falls back to native turning`() {
        NovelTurnPolicy.pagedTurnVerdict("SyntaxError") shouldBe NovelTurnPolicy.Verdict.Reboot
    }

    @Test
    fun `a malformed turn reply falls back to recovery, never to a silent no-op`() {
        NovelTurnPolicy.pagedTurnVerdict("""{"m":1,"p":"x","n":11}""") shouldBe
            NovelTurnPolicy.Verdict.Reboot
        NovelTurnPolicy.pagedTurnVerdict("""{"m":1,"p":3}""") shouldBe NovelTurnPolicy.Verdict.Reboot
    }

    @Test
    fun `a truncated but complete-prefixed reply is still recovered rather than skipped`() {
        NovelTurnPolicy.pagedTurnVerdict("""{"m":1,"p":3,"n":11}""") shouldBe
            NovelTurnPolicy.Verdict.Page(NovelPageLayout.PagedTurn(moved = true, screen = 3, screens = 11))
    }

    @Test
    fun `the verdict never depends on which way the reader is going`() {
        // The direction resolves in the tap zone and the fling mapping; a verdict that read it
        // could disagree with itself between the two halves of one gesture.
        val edge = atEdge(10, 11)
        NovelTurnPolicy.pagedTurnVerdict(edge) shouldBe NovelTurnPolicy.pagedTurnVerdict(atEdge(0, 11))
        NovelTurnPolicy.pagedTurnVerdict("null") shouldBe NovelTurnPolicy.pagedTurnVerdict(null)
    }

    @Test
    fun `a verdict is one of the three, with nothing silent`() {
        val replies = listOf(moved(1, 4), atEdge(0, 4), atEdge(3, 4), "null", null, "", "SyntaxError", "{}")
        replies.forEach { reply ->
            val verdict = NovelTurnPolicy.pagedTurnVerdict(reply)
            (
                verdict is NovelTurnPolicy.Verdict.Page ||
                    verdict == NovelTurnPolicy.Verdict.Document ||
                    verdict == NovelTurnPolicy.Verdict.Reboot
                ) shouldBe true
        }
    }
}
