// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.sample

/**
 * Loading percentages are presentation-only. Publishing every source tick makes every visible
 * placeholder recompose independently, competing with the frames the reader is trying to draw.
 * Ten updates a second still reads as live, including the final 100%.
 */
internal const val LOADING_PROGRESS_INTERVAL_MS = 100L

@OptIn(FlowPreview::class)
internal fun <T> Flow<T>.forLoadingProgress(): Flow<T> = flow {
    var latest: T? = null
    var completed = false
    try {
        this@forLoadingProgress
            .onEach { latest = it }
            .sample(LOADING_PROGRESS_INTERVAL_MS)
            .collect { emit(it) }
        completed = true
    } finally {
        // sample() drops the tail when the source completes. The last value matters more than
        // any intermediate one, and emitting it once more if already sampled is harmless.
        if (completed) latest?.let { emit(it) }
    }
}
// KMK <--
