// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

/** The existing disable-zoom-out control releases the clamp in both continuous variants. */
internal fun resolveContinuousZoomLock(zoomOutDisabled: Boolean): Boolean = !zoomOutDisabled
// KMK <--
