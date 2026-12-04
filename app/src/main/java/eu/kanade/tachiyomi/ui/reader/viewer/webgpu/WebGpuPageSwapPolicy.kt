// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

/** Whether a decoded replacement should fade in over its predecessor. */
internal fun shouldFadeDecodedReplacement(
    oldWasOnScreen: Boolean,
    fromPreview: Boolean,
    oldWasComposePlaceholder: Boolean,
): Boolean {
    return oldWasOnScreen && !fromPreview && !oldWasComposePlaceholder
}
// KMK <--
