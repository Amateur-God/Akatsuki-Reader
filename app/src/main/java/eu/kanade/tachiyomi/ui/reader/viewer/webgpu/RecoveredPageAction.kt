// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

internal data class RecoveredPageAction(
    val installReplacement: Boolean,
    val updateCurrent: Boolean,
    val queue: Boolean,
)

/** What a rebuild must replace and whether this attempt should decode it immediately. */
internal fun recoveredPageAction(wasCurrent: Boolean, requeue: Boolean): RecoveredPageAction {
    return RecoveredPageAction(
        installReplacement = wasCurrent || requeue,
        updateCurrent = wasCurrent,
        queue = requeue,
    )
}
// KMK <--
