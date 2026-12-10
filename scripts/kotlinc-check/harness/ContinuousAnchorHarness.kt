import ca.mpreg.webgpuviewer.viewer.continuousScrollAfterPageHeightChange
import ca.mpreg.webgpuviewer.viewer.shouldHoldDocumentEndAfterPageHeightChange
import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelChapterPage
import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelContinuous
import java.io.File

private var failures = 0

private fun check(label: String, condition: Boolean) {
    if (condition) {
        println("ok: $label")
    } else {
        failures++
        println("FAIL: $label")
    }
}

private fun contains(label: String, haystack: String, needle: String) =
    check(label, haystack.contains(needle))

private fun close(actual: Double, expected: Double): Boolean = kotlin.math.abs(actual - expected) < 0.0001

fun main() {
    check(
        "decode growth preserves the absolute reading offset",
        close(
            continuousScrollAfterPageHeightChange(1_600.0, 1_920f, 8_192f, viewportResized = false),
            1_600.0,
        ),
    )
    check(
        "decode growth near the placeholder bottom cannot teleport to the decoded page bottom",
        close(
            continuousScrollAfterPageHeightChange(1_900.0, 1_920f, 8_192f, viewportResized = false),
            1_900.0,
        ),
    )
    check(
        "decode shrink stops at the new page bottom instead of rescaling the reader through it",
        close(
            continuousScrollAfterPageHeightChange(1_600.0, 1_920f, 1_000f, viewportResized = false),
            1_000.0,
        ),
    )
    check(
        "a real viewport resize retains fractional progress",
        close(
            continuousScrollAfterPageHeightChange(1_600.0, 1_920f, 3_840f, viewportResized = true),
            3_200.0,
        ),
    )
    check(
        "a real viewport shrink retains fractional progress",
        close(
            continuousScrollAfterPageHeightChange(1_600.0, 3_840f, 1_920f, viewportResized = true),
            800.0,
        ),
    )
    check(
        "an unchanged height leaves the offset alone",
        continuousScrollAfterPageHeightChange(1_600.0, 1_920f, 1_920f, false) == 1_600.0,
    )
    check(
        "an unmeasured old height leaves the offset alone",
        continuousScrollAfterPageHeightChange(1_600.0, 0f, 8_192f, false) == 1_600.0,
    )
    check(
        "an unmeasured new height leaves the offset alone",
        continuousScrollAfterPageHeightChange(1_600.0, 1_920f, 0f, false) == 1_600.0,
    )
    check(
        "an invalid height leaves the offset alone",
        continuousScrollAfterPageHeightChange(1_600.0, Float.NaN, 8_192f, false) == 1_600.0,
    )
    check(
        "a placeholder being at its old bottom does not pin the reader to the decoded bottom",
        !shouldHoldDocumentEndAfterPageHeightChange(viewportResized = false, wasAtDocumentEnd = true),
    )
    check(
        "a viewport resize retains a real document-end pin",
        shouldHoldDocumentEndAfterPageHeightChange(viewportResized = true, wasAtDocumentEnd = true),
    )
    check(
        "viewport resizing never manufactures an end pin",
        !shouldHoldDocumentEndAfterPageHeightChange(viewportResized = true, wasAtDocumentEnd = false),
    )

    val state = File(
        "external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/viewer/ImageViewerContinuousState.kt",
    ).readText()
    check(
        "the real capture path uses the decode-aware end-pin policy",
        "wasPinned = shouldHoldDocumentEndAfterPageHeightChange(" in state,
    )

    // ------------------------------------------------------------------ novel reader (issues #125 / #127)
    //
    // The book reader's own anchor stability, at the two seams the reported symptoms came from.
    // These read the real scripts the viewer builds its documents with, so a regression in them
    // fails here rather than on a device.

    val bridge = eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelPageLayout.PAGED_BRIDGE_SCRIPT
    val measure = eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelContinuous.PROBE

    // --- #125: a paged tap or fling must never be a silent no-op -------------------------------
    //
    // The reported symptom was "page no turn" with no scroll, no turn and no log. The verdict
    // rule lives in NovelTurnPolicy; the thing that makes it reachable is the bridge answering
    // *something* after a resize or a late font, which is only possible if its recovery
    // listeners exist before the first measurement is attempted.
    contains(
        "the bridge registers its resize recovery before its first setup",
        bridge,
        "window.addEventListener('resize', resettle)",
    )
    check(
        "the resize recovery is registered outside the post-measure ready branch",
        bridge.indexOf("addEventListener('resize', resettle)") <
            bridge.indexOf("self.setup = function"),
    )
    contains("a failed recovery re-measure leaves the bridge unready", bridge, "if (!measure()) return null;")
    contains(
        "the bridge refuses a turn it has no geometry for rather than faking one",
        bridge,
        "if (!self.ready) return null;",
    )

    // --- #127: the page-count republish, and the boundaries of the value ---------------------
    //
    // The count is display-only geometry: nothing invented before measurement, and the last
    // virtual page reachable in continuous mode.
    val geometry = eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelPageGeometry
    val field = eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelStatusLine.Field.PAGE
    val none = emptySet<eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelStatusLine.Field>()
    check(
        "enabling the page count obliges exactly one republish",
        geometry.republishOnFieldChange(none, setOf(field)),
    )
    check(
        "disabling it asks for no new measurement",
        !geometry.republishOnFieldChange(setOf(field), none),
    )
    check(
        "a paged document with no measured total shows nothing",
        geometry.pageCountOf(
            isPagedMode = true,
            pagedScreens = null,
            scrollFraction = 0f,
            continuousProbe = null,
        ) == null,
    )
    check(
        "a continuous section that fits one screen reads as one of one",
        NovelChapterPage.parseContinuous("""{"i":2,"f":1,"pf":0,"n":1}""") == NovelChapterPage(1, 1),
    )
    check(
        "a partial last page is reachable rather than stopping one short",
        NovelChapterPage.parseContinuous("""{"i":2,"f":0.9,"pf":1,"n":11}""") == NovelChapterPage(11, 11),
    )

    // The one-shot republish shares the probe's measurement and installs nothing of its own.
    contains(
        "the republish reuses the settled probe's measurement",
        eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelContinuous.PUBLISH_CHAPTER_PAGE,
        "measureChapterPage()",
    )
    contains(
        "the republish carries the document epoch so a stale section cannot answer",
        eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelContinuous.PUBLISH_CHAPTER_PAGE,
        "window.KmkEpoch",
    )
    // `n` and `pf` are the two fields the count reads; `f` remains the reading position.
    contains("the probe measures the section's screen total", measure, "n: pages")
    contains("the probe measures the section's scrollable range", measure, "pageRange")
    check(
        "the probe never reports a zero page total",
        measure.contains("Math.max(1, Math.ceil(h / viewport))"),
    )

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
