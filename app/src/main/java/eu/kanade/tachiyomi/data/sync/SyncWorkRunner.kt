// KMK -->
package eu.kanade.tachiyomi.data.sync

/**
 * Runs the backup and upload half of [SyncDataJob], routing recoverable failures to the worker's
 * existing notification path. Keeping this boundary Android-free lets the OOM regression be tested
 * against the same code the worker executes.
 */
internal suspend fun runSyncWork(
    work: suspend () -> Unit,
    onFailure: (Throwable) -> Unit,
) {
    try {
        work()
    } catch (e: Exception) {
        onFailure(e)
    } catch (e: OutOfMemoryError) {
        // Backup creation happens before SyncYomiSyncService's own OOM guard. A large resume-
        // triggered backup can therefore escape the worker unless it is handled at this boundary.
        // Other Error types still propagate: only heap exhaustion is a recoverable sync failure.
        onFailure(e)
    }
}
// KMK <--
