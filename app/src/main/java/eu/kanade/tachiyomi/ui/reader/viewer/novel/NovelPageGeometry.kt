// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.novel

/**
 * The status line's page count: which value belongs on screen for the layout in force, and what
 * has to be re-published when the thing that drives it changes.
 *
 * ### Why this is its own file
 *
 * The count is display-only geometry — `NovelProgress.Position` still owns the reading position,
 * and `bookProgressPercent` still owns the whole-entry indicator — but it is the one status field
 * the host has to *measure* rather than read, and its measurement is spread across two documents
 * with two different scripts. Keeping the "which value, and when to ask again" rule here means a
 * harness can drive continuous, paged, double, single-screen and boundary cases without a WebView.
 *
 * ### The two surfaces, and why they do not agree by accident
 *
 * A **continuous** section is measured by the probe's own `n`/`pf` pair: `n` counts viewport
 * screens in the active `kmk-seg` and `pf` spans the scrollable range so the partial last page is
 * reachable. A **paged or double** section is measured by `KmkPaged`, whose `screens` already
 * counts screens of `columns` columns rather than individual columns — which is why double mode
 * needs no formula of its own.
 *
 * Both are re-published on reflows, because a font change or a viewport change renumbers every
 * page and a stale total is a wrong page count, not a late one.
 */
object NovelPageGeometry {

    /**
     * The page count for the layout on screen, or null when nothing has measured it yet.
     *
     * Null is deliberate and load-bearing: the status line omits the field rather than rendering
     * a `1/1` it invented, and "the toggle does nothing" is what the reader saw whenever this was
     * the only path to a value.
     *
     * [pagedScreens] is the bridge's total for the document on screen; [scrollFraction] is the
     * same fraction the bottom navigator's slider reads, so a paged turn, a seek and a restored
     * position all land on the same page the bar shows.
     */
    fun pageCountOf(
        isPagedMode: Boolean,
        pagedScreens: Int?,
        scrollFraction: Float,
        continuousProbe: NovelChapterPage?,
    ): NovelChapterPage? {
        if (!isPagedMode) return continuousProbe
        val screens = pagedScreens ?: return null
        return NovelChapterPage.fromFraction(scrollFraction, screens)
    }

    /**
     * Whether turning the Page count field on or off obliges the host to publish the geometry it
     * already holds.
     *
     * The failure this pins: the viewer holds the measured total from the moment a document lays
     * out, but nothing re-asked for it when the reader switched the chip on *after* that. Opening
     * the Reading appearance tab and enabling **Page count** therefore showed nothing at all —
     * not a stale count, nothing — until the reader happened to scroll, resize, reflow or turn.
     *
     * Only an absent→present transition obliges a republish. Nothing new has to be measured when
     * any other field changes, when the chip was already on, or when it is switched *off* — a
     * field nobody can see is not worth measuring, and turning it back on measures again.
     */
    fun republishOnFieldChange(
        previous: Set<NovelStatusLine.Field>,
        next: Set<NovelStatusLine.Field>,
    ): Boolean = !pageCountEnabled(previous) && pageCountEnabled(next)

    /** Whether the page count is currently asked for on the status line. */
    fun pageCountEnabled(fields: Set<NovelStatusLine.Field>): Boolean =
        NovelStatusLine.Field.PAGE in fields

    /**
     * How the host asks the document on screen to answer again.
     *
     * A continuous document is re-asked through a one-shot publish, because the settled reporter
     * guards its own re-install and answers nothing to a second evaluation; a paged one is
     * re-asked through the bridge's own idempotent setup, which re-measures and re-publishes from
     * inside `measure()`.
     */
    enum class Republish { PUBLISH, PAGED_SETUP }

    fun republishFor(isPagedMode: Boolean): Republish =
        if (isPagedMode) Republish.PAGED_SETUP else Republish.PUBLISH
}
// KMK <--
