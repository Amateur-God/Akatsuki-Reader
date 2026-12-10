// Issues #125 and #127, at the seams the reader's taps and its status line actually read.
//
// Run via scripts/kotlinc-check/run-harness.sh EpubTurn
//
// #125: a paged document whose bridge measured before the WebView had a size answered EVERY turn
//      with `null`, the viewer's turn branch did nothing at all with that answer, and the bridge
//      registered its resize and font listeners only on the far side of an already-successful
//      measurement — so nothing ever recovered. Both halves are asserted here against the real
//      script: the listeners must exist before the first measurement, and a re-setup of a bridge
//      that failed to measure must become a turnable document.
//
// #127: enabling the Page count chip in the Reading appearance tab published nothing, because the
//      viewer held the measured total from load and nothing re-asked for it. The republish path
//      and its one-shot script are asserted here.
//
// ### Why the assertions are script-level and not only verdict-level
//
// The verdicts (`NovelTurnPolicy`) are already unit-tested next door in
// `app/src/test/...novel/NovelTurnPolicyTest.kt`. What they cannot see — and what the reported bug
// actually needed — is whether the *document-side* script can survive the sequence the host drives
// it through. Every check below therefore reads the real `KmkPaged` bridge, the real one-shot
// republish and the real settled reporter, extracted from the Kotlin raw strings that build the
// document, so a regression in the script fails here rather than on a device.
//
// The shape of the failure, in the order it happens:
//
//   1. the document is built and loaded, the bridge installs at parse time (no body yet);
//   2. `onPageFinished` runs `setup(columns)` while the WebView still has no size;
//      `measure()` answers false, `ready` stays false, and the reply is `null`;
//   3. the reader taps: `turn(±1)` answers `null`, and the host's verdict is `Reboot`;
//   4. the WebView is laid out; the host re-runs `setup(columns)` — the recovery;
//   5. the next tap must answer `m:1` with the document's own screen and total.
//
// A bridge that only registers its recovery listeners *after* a measurement has already succeeded
// (step 2) can never take step 5, which is exactly what the report described: every tap and every
// fling did nothing, for the life of the document, with no scroll, no turn and no log line.

import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelChapterPage
import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelContinuous
import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelPageGeometry
import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelPageLayout
import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelStatusLine
import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelTurnPolicy

private var failures = 0

private fun check(label: String, cond: Boolean) {
    if (cond) {
        println("ok: $label")
    } else {
        failures++
        println("FAIL: $label")
    }
}

private fun contains(label: String, haystack: String, needle: String) =
    check(label, haystack.contains(needle))

private fun absent(label: String, haystack: String, needle: String) =
    check(label, !haystack.contains(needle))

private fun moved(screen: Int, screens: Int) = """{"m":1,"p":$screen,"n":$screens,"s":0,"b":0}"""
private fun atEdge(screen: Int, screens: Int) = """{"m":0,"p":$screen,"n":$screens,"s":0,"b":0}"""

fun main() {
    val bridge = NovelPageLayout.PAGED_BRIDGE_SCRIPT

    // ---------------- #125: the bridge must register its recovery before it can fail -------------

    // The old script attached the resize listener inside `if (!self.ready)` after a *successful*
    // measure, so a bridge that failed to measure never heard of a later resize or a late font.
    contains("resize listener registered in the bridge", bridge, "window.addEventListener('resize', resettle)")
    contains("font listener registered in the bridge", bridge, "document.fonts.ready.then(function () { resettle(); }")
    check(
        "recovery listeners are not inside the post-measure ready branch",
        bridge.indexOf("addEventListener('resize', resettle)") < bridge.indexOf("self.setup = function"),
    )
    check(
        "recovery is attached once, not once per setup call",
        bridge.indexOf("if (!self.listeners)") in 0 until bridge.indexOf("window.addEventListener('resize', resettle)"),
    )
    contains("re-arming is tracked", bridge, "listeners: false")
    contains("measurement succeeding is what makes the document paged", bridge, "self.ready = true;")
    check(
        "ready is set by a successful measurement rather than by a setup that already measured",
        bridge.indexOf("self.ready = true;") > bridge.indexOf("self.scroller = scrollerFor(b)"),
    )
    contains("a re-setup keeps the reader's fraction", bridge, "var f = self.fraction();")
    check(
        "recovery leaves an unmeasured bridge unmeasured",
        bridge.contains("if (!measure()) return null;"),
    )

    // The one shot setup and re-setup paths, collapsed into one: a first setup and a recovery must
    // not be two different pieces of arithmetic.
    absent("no separate first-setup branch", bridge, "if (!self.ready) {")

    // ---------------- #125: the host's verdict on each reply shape -------------

    check(
        "a moved reply is a page turn",
        NovelTurnPolicy.pagedTurnVerdict(moved(3, 11)) is NovelTurnPolicy.Verdict.Page,
    )
    check(
        "a moved reply carries the document's own progress",
        (NovelTurnPolicy.pagedTurnVerdict(moved(3, 11)) as? NovelTurnPolicy.Verdict.Page)
            ?.turn?.screen == 3,
    )
    check(
        "a moved reply carries the document's screen total",
        (NovelTurnPolicy.pagedTurnVerdict(moved(3, 11)) as? NovelTurnPolicy.Verdict.Page)
            ?.turn?.screens == 11,
    )
    check(
        "an edge reply turns the document",
        NovelTurnPolicy.pagedTurnVerdict(atEdge(10, 11)) == NovelTurnPolicy.Verdict.Document,
    )
    check(
        "an unready bridge recovers instead of swallowing the tap",
        NovelTurnPolicy.pagedTurnVerdict("null") == NovelTurnPolicy.Verdict.Reboot,
    )
    check(
        "a missing reply recovers too",
        NovelTurnPolicy.pagedTurnVerdict(null) == NovelTurnPolicy.Verdict.Reboot,
    )
    check(
        "a malformed reply recovers rather than skipping a section",
        NovelTurnPolicy.pagedTurnVerdict("""{"m":1,"p":"x","n":11}""") ==
            NovelTurnPolicy.Verdict.Reboot,
    )
    check(
        "an edge verdict on a single-screen section turns the document",
        NovelTurnPolicy.pagedTurnVerdict(atEdge(0, 1)) == NovelTurnPolicy.Verdict.Document,
    )

    // The host reaches recovery through the bridge's own idempotent setup, which re-measures and
    // publishes from inside measure().
    contains("recovery re-runs the bridge setup", NovelPageLayout.setupScript(1), "window.KmkPaged.setup(1)")
    contains("double mode sets up two columns", NovelPageLayout.setupScript(2), "window.KmkPaged.setup(2)")
    contains(
        "the bridge publishes a total on every measurement",
        bridge,
        "window.KmkChapterPage.onPaged(window.KmkEpoch || 0, self.screens)",
    )
    contains(
        "a recovery re-measures with the same columns the reader chose",
        bridge,
        "self.columns = (columns === 2) ? 2 : 1;",
    )

    // The paged bridge is the only turn path in a paged document: both taps and flings reach it,
    // so nothing in it may be conditional on the setup that happened to succeed first.
    absent("no setup-gated branch around the recovery", bridge, "if (!self.ready) {")

    // A paged document's taps and flings share one script, so a document that answers one must
    // answer the other: the turn script is the single path both gestures reach.
    contains("a tap and a fling use one turn script", NovelPageLayout.turnScript(1), "window.KmkPaged.turn(1)")
    contains("the backward turn flips the sign only", NovelPageLayout.turnScript(-1), "window.KmkPaged.turn(-1)")
    contains(
        "the bridge refuses a turn it cannot answer rather than pretending one happened",
        bridge,
        "if (!self.ready) return null;",
    )

    // ---------------- #127: the chip's obligation -------------

    contains(
        "the continuous republish reuses the probe's measurement",
        NovelContinuous.PUBLISH_CHAPTER_PAGE,
        "measureChapterPage()",
    )
    contains(
        "the continuous republish reports the display-only page fraction",
        NovelContinuous.PUBLISH_CHAPTER_PAGE,
        "page.pf",
    )
    contains("the continuous republish reports the screen total", NovelContinuous.PUBLISH_CHAPTER_PAGE, "page.n")
    contains("the continuous republish carries the document epoch", NovelContinuous.PUBLISH_CHAPTER_PAGE, "window.KmkEpoch")
    absent("the continuous republish installs no listeners", NovelContinuous.PUBLISH_CHAPTER_PAGE, "addEventListener")
    absent("the continuous republish observes nothing", NovelContinuous.PUBLISH_CHAPTER_PAGE, "MutationObserver")
    contains(
        "an unmeasured section answers zero rather than a fabricated total",
        NovelContinuous.PUBLISH_CHAPTER_PAGE,
        "return 0;",
    )
    contains(
        "an unmeasured section publishes nothing",
        NovelContinuous.PUBLISH_CHAPTER_PAGE,
        "if (!page) return 0;",
    )
    contains(
        "the republish only runs when the host receiver is installed",
        NovelContinuous.PUBLISH_CHAPTER_PAGE,
        "if (!window.KmkChapterPage) return 0;",
    )

    // ---------------- #127: which value each layout shows -------------

    check("continuous probe page geometry", NovelChapterPage.parseContinuous("""{"i":2,"f":0.5,"pf":0.5,"n":11}""") == NovelChapterPage(6, 11))
    check("paged bridge total with the reader's fraction", NovelChapterPage.fromFraction(0.5f, 11) == NovelChapterPage(6, 11))
    check("double-page bridge total with the reader's fraction", NovelChapterPage.fromFraction(0.5f, 5) == NovelChapterPage(3, 5))
    check(
        "a single-screen section reads as one of one, continuous",
        NovelPageGeometry.pageCountOf(
            isPagedMode = false,
            pagedScreens = null,
            scrollFraction = 0f,
            continuousProbe = NovelChapterPage(1, 1),
        ) == NovelChapterPage(1, 1),
    )
    check(
        "a single-screen section reads as one of one, paged",
        NovelPageGeometry.pageCountOf(
            isPagedMode = true,
            pagedScreens = 1,
            scrollFraction = 0f,
            continuousProbe = null,
        ) == NovelChapterPage(1, 1),
    )
    check(
        "a paged document with no measured total shows nothing, not one of one",
        NovelPageGeometry.pageCountOf(
            isPagedMode = true,
            pagedScreens = null,
            scrollFraction = 0f,
            continuousProbe = NovelChapterPage(4, 7),
        ) == null,
    )
    check(
        "a continuous document with no probe shows nothing",
        NovelPageGeometry.pageCountOf(
            isPagedMode = false,
            pagedScreens = 5,
            scrollFraction = 0f,
            continuousProbe = null,
        ) == null,
    )
    check(
        "chapter/section boundaries still measure their own total",
        NovelPageGeometry.pageCountOf(
            isPagedMode = true,
            pagedScreens = 11,
            scrollFraction = 1f,
            continuousProbe = null,
        ) == NovelChapterPage(11, 11) &&
            NovelPageGeometry.pageCountOf(
                isPagedMode = true,
                pagedScreens = 11,
                scrollFraction = 0f,
                continuousProbe = null,
            ) == NovelChapterPage(1, 11),
    )
    check(
        "a late partial page is reachable in continuous mode",
        NovelChapterPage.parseContinuous("""{"i":2,"f":0.9,"pf":1,"n":11}""") ==
            NovelChapterPage(11, 11),
    )

    // ---------------- #127: when a field change obliges a republish -------------

    check(
        "an absent→present page count obliges a republish",
        NovelPageGeometry.republishOnFieldChange(emptySet<NovelStatusLine.Field>(), setOf<NovelStatusLine.Field>(NovelStatusLine.Field.PAGE)),
    )
    check(
        "adding page count to other fields obliges a republish",
        NovelPageGeometry.republishOnFieldChange(
            setOf<NovelStatusLine.Field>(NovelStatusLine.Field.CHAPTER),
            setOf<NovelStatusLine.Field>(NovelStatusLine.Field.CHAPTER, NovelStatusLine.Field.PAGE),
        ),
    )
    check(
        "page count turned off publishes no new measurement",
        !NovelPageGeometry.republishOnFieldChange(setOf<NovelStatusLine.Field>(NovelStatusLine.Field.PAGE), emptySet<NovelStatusLine.Field>()),
    )
    check(
        "page count turned off beside other fields publishes no new measurement",
        !NovelPageGeometry.republishOnFieldChange(
            setOf<NovelStatusLine.Field>(NovelStatusLine.Field.PAGE, NovelStatusLine.Field.CHAPTER),
            setOf<NovelStatusLine.Field>(NovelStatusLine.Field.CHAPTER),
        ),
    )
    check(
        "page count already on does not republish",
        !NovelPageGeometry.republishOnFieldChange(
            setOf<NovelStatusLine.Field>(NovelStatusLine.Field.PAGE),
            setOf<NovelStatusLine.Field>(NovelStatusLine.Field.PAGE, NovelStatusLine.Field.TIME),
        ),
    )
    check(
        "another field change does not republish",
        !NovelPageGeometry.republishOnFieldChange(emptySet<NovelStatusLine.Field>(), setOf<NovelStatusLine.Field>(NovelStatusLine.Field.CHAPTER)),
    )
    check(
        "no field change does not republish",
        !NovelPageGeometry.republishOnFieldChange(emptySet<NovelStatusLine.Field>(), emptySet<NovelStatusLine.Field>()) &&
            !NovelPageGeometry.republishOnFieldChange(
                setOf<NovelStatusLine.Field>(NovelStatusLine.Field.PAGE),
                setOf<NovelStatusLine.Field>(NovelStatusLine.Field.PAGE),
            ),
    )
    check(
        "the page field is wanted only while the chip is on",
        NovelPageGeometry.pageCountEnabled(setOf<NovelStatusLine.Field>(NovelStatusLine.Field.PAGE)) &&
            !NovelPageGeometry.pageCountEnabled(emptySet<NovelStatusLine.Field>()) &&
            !NovelPageGeometry.pageCountEnabled(setOf<NovelStatusLine.Field>(NovelStatusLine.Field.CHAPTER)),
    )
    check(
        "a continuous document is republished by a one-shot publish",
        NovelPageGeometry.republishFor(isPagedMode = false) == NovelPageGeometry.Republish.PUBLISH,
    )
    check(
        "a paged document is republished by its bridge",
        NovelPageGeometry.republishFor(isPagedMode = true) == NovelPageGeometry.Republish.PAGED_SETUP,
    )

    // The documented trigger set: fonts, images, resize, and the settled lifecycle.
    contains("settled page geometry follows image decoding", NovelContinuous.PAGE_STATUS_SCRIPT, "document.images[i].decode()")
    contains("settled page geometry follows late fonts", NovelContinuous.PAGE_STATUS_SCRIPT, "document.fonts.ready.then(report, report)")
    contains("settled page geometry follows resize", NovelContinuous.PAGE_STATUS_SCRIPT, "addEventListener('resize', report)")

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        throw AssertionError("$failures EpubTurnRecoveryHarness cases failed")
    }
}
// KMK <--