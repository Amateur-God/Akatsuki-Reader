// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.novel

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Runs one growth script and returns only after its WebView callback has completed the host's
 * window bookkeeping.
 *
 * `evaluateJavascript` is asynchronous. If the calling coroutine returns after merely queueing
 * the script, the next probe sees no active growth job and selects the same boundary again.
 */
internal suspend fun runNovelGrowthScript(evaluate: (onComplete: () -> Unit) -> Unit) {
    suspendCancellableCoroutine { continuation ->
        evaluate {
            if (continuation.isActive) continuation.resume(Unit)
        }
    }
}
// KMK <--
