// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.novel

/**
 * The host's turning rules for a paged document: what one tap or one fling *means*, decided from
 * the bridge's answer rather than from the document's willingness to answer.
 *
 * ### Why this is its own file
 *
 * A page turn is the thing a reader can see go wrong most completely — the screen does nothing at
 * all, with no error and no chrome change — and every one of the decisions below used to sit
 * inline in `NovelWebViewer`, where only a device could exercise them. This is the Android-free
 * half of that: the verdict, not the WebView that carries it out.
 *
 * ### The rule that was missing
 *
 * A paged document turns through `KmkPaged`, and the bridge answers `null` whenever it has not
 * measured yet. The viewer used to read that `null` as *nothing at all*: not a page turn, not a
 * document turn, not even a log line. One failed measurement therefore left every subsequent tap
 * and fling silently dead — which is exactly the "epub, to turn the page, its broken" report, and
 * it never recovered by itself because the bridge only registered its resize and font listeners
 * after a measurement had already succeeded.
 *
 * A `null` reply now means **the bridge is not ready**, and the host's own answer to that is to
 * re-run its setup: the bridge is idempotent, re-measures, and the next tap turns. A reply that
 * exists and says `moved = 0` keeps its meaning — the document is at its edge in that direction,
 * so the turn becomes a document turn, the same verdict the continuous path takes from an unmoved
 * scroll.
 */
object NovelTurnPolicy {

    /** What the host does about one turn request in a paged document. */
    sealed interface Verdict {
        /** The reader moved to a new screen of the same document. [turn] is the bridge's reply. */
        data class Page(val turn: NovelPageLayout.PagedTurn) : Verdict

        /** The document is at its edge in that direction; the turn becomes a document turn. */
        object Document : Verdict

        /** The bridge gave no answer; re-run its setup so the next turn has one. */
        object Reboot : Verdict
    }

    /**
     * The host's verdict on one paged turn.
     *
     * [reply] is the raw string `evaluateJavascript` handed back — the JSON encoding of the
     * bridge's answer, the four characters `null` for a bridge that has not measured, or `null`
     * itself when the script never ran at all. It is deliberately the *only* input: the turn's
     * direction is the caller's business (the tap zone and the fling already resolved it), and a
     * verdict that depended on the direction could disagree about whether a turn happened at all
     * between the forward and backward halves of the same gesture.
     */
    fun pagedTurnVerdict(reply: String?): Verdict {
        val turn = NovelPageLayout.parseTurn(reply) ?: return Verdict.Reboot
        return if (turn.moved) Verdict.Page(turn) else Verdict.Document
    }
}
// KMK <--
