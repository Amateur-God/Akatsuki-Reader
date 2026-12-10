// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

/**
 * Replace a derived spread reference without abandoning its renderer-owned tile state.
 * The new reference is installed before cleanup so a re-entrant lookup cannot see the old one.
 */
internal inline fun <T> replaceSpreadReference(
    current: T?,
    replacement: T?,
    install: (T?) -> Unit,
    cleanup: (T) -> Unit,
) {
    if (current === replacement) return
    install(replacement)
    if (current != null) cleanup(current)
}
// KMK <--
