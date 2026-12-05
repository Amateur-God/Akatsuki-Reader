// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

/** Per-chapter write coalescing with an explicit final-write escape hatch. */
internal class ReadingPositionSaveGate(private val throttleMs: Long) {
    private var lastSaveAtMs = 0L
    private var lastSavedChapterId = -1L

    fun shouldSave(chapterId: Long, now: Long, force: Boolean): Boolean {
        if (force || chapterId != lastSavedChapterId) {
            lastSavedChapterId = chapterId
            lastSaveAtMs = now
            return true
        }
        val elapsed = now - lastSaveAtMs
        if (elapsed < 0 || elapsed >= throttleMs) {
            lastSaveAtMs = now
            return true
        }
        return false
    }
}
// KMK <--
