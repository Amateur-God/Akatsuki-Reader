package upscale.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * How many readers are on screen.
 *
 * Download-time upscaling is background work, so it yields while someone is reading: it would
 * otherwise compete for the same cores (and the same native inference permit) as the pages being
 * looked at, and a chapter rewrite could swap the very files an open viewer is reading.
 *
 * Process-wide on purpose: WorkManager runs download upscales in the app process, so the worker
 * and the reader see the same counter. The count tolerates more than one reader even though there
 * is one in practice.
 */
object ReaderUpscaleGate {
    private val _openReaders = MutableStateFlow(0)
    val openReaders: StateFlow<Int> = _openReaders.asStateFlow()

    fun readerOpened() {
        _openReaders.update { it + 1 }
    }

    fun readerClosed() {
        _openReaders.update { (it - 1).coerceAtLeast(0) }
    }

    /**
     * Suspends while any reader is open, returns immediately otherwise. Called between pages and
     * right before a chapter is swapped in, so an open reader pauses the rewrite instead of
     * racing it.
     */
    suspend fun awaitNoReaders() {
        _openReaders.first { it == 0 }
    }
}
