// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.novel

/**
 * Dispatches one touch event to both the gesture detector and the view.
 *
 * A [android.view.View.OnTouchListener] returning `false` would normally leave event delivery to
 * [android.view.View.onTouchEvent], but it would not make a *view* claim `ACTION_DOWN` when it
 * would otherwise reject it. The gesture detector needs the complete down/move/up stream. We call
 * the view's ordinary handler ourselves (so native scrolling still happens), combine both consumed
 * answers, and report `true` whenever either consumer claimed the event. The listener must not let
 * [android.view.View.dispatchTouchEvent] call [android.view.View.onTouchEvent] a second time.
 */
internal object NovelTouchDispatch {
    fun <Event> dispatch(
        event: Event,
        gestureDetectorOnTouchEvent: (Event) -> Boolean,
        viewOnTouchEvent: (Event) -> Boolean,
    ): Boolean {
        val gestureConsumed = gestureDetectorOnTouchEvent(event)
        val viewConsumed = viewOnTouchEvent(event)
        return gestureConsumed || viewConsumed
    }
}
// KMK <--
