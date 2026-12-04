// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

/**
 * Transient WebGPU controls owned by the Activity rather than by a preference snapshot.
 *
 * This is intentionally not the old 756-line configuration class. Shared preferences live in
 * [WebGpuSettingsBridge]; only controls that are outside Mihon's settings model belong here.
 */
class HyoukanWebGpuConfig internal constructor() {
    /** Pair from the cover instead of leaving it solo. Reset when the viewer is rebuilt. */
    var shiftDoublePage: Boolean = false
}

/** Compatibility name used by the existing Activity and ReaderActivity call sites. */
typealias WebGpuConfig = HyoukanWebGpuConfig

/** Rebuilds pairings, not decoded images, after the spread-shift control changes. */
fun WebGpuViewer.refreshSpreads() {
    refreshSpreadPairing()
}
// KMK <--
