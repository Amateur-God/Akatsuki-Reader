package eu.kanade.tachiyomi.data.backup.create

import java.io.IOException

/**
 * Decides which failure a backup run reports once it can no longer continue.
 *
 * The write of the file and the validation that follows it both run inside one "failure"
 * path: the half-written output is removed, and the caller gets a failure it can report. That
 * path catches everything an app can survive, which is why it must not silently turn an
 * [OutOfMemoryError] - the one failure this backup path was shown to hit - into a process death
 * with an incomplete file left on disk.
 *
 * An [OutOfMemoryError] is reported as an [IOException] so the ordinary failure path runs and the
 * caller sees a backup error rather than a fatal error. Every other throwable is returned
 * unchanged: this is not a place to make any other failure look like something it is not.
 */
object BackupFailurePolicy {

    /** The throwable to report for [error]. */
    fun reportedFailure(error: Throwable): Throwable = when (error) {
        is OutOfMemoryError -> IOException("Not enough memory to create this backup", error)
        else -> error
    }
}
