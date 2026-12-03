// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import java.util.WeakHashMap

private class SpreadSideState {
    var bytes: ByteArray? = null
    var rescaleInFlight = false
}

private val spreadSideStates = WeakHashMap<ViewerReaderPage, SpreadSideState>()

@Synchronized
private fun spreadSideState(page: ViewerReaderPage): SpreadSideState =
    spreadSideStates.getOrPut(page) { SpreadSideState() }

/** Original bytes retained only when the live budget permits a height-match working set. */
internal var ViewerReaderPage.spreadBytes: ByteArray?
    get() = spreadSideState(this).bytes
    set(value) {
        spreadSideState(this).bytes = value
    }

internal var ViewerReaderPage.rescaleInFlight: Boolean
    get() = spreadSideState(this).rescaleInFlight
    set(value) {
        spreadSideState(this).rescaleInFlight = value
    }

internal fun ViewerReaderPage.clearSpreadSideState() {
    synchronized(spreadSideStates) { spreadSideStates.remove(this) }
}
// KMK <--
