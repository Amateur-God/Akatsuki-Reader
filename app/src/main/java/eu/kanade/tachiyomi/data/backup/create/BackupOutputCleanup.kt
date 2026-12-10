package eu.kanade.tachiyomi.data.backup.create

import java.io.IOException

/**
 * What removing a backup run's incomplete output left behind.
 */
sealed interface IncompleteOutputCleanup {

    /** There was no output to remove, or it is gone. */
    object Gone : IncompleteOutputCleanup

    /**
     * The output is still on disk.
     *
     * @param reason why the removal could not be confirmed.
     * @param location where the file is, so the failure a user reads says where to look.
     */
    data class StillPresent(val reason: String, val location: String) : IncompleteOutputCleanup
}

/**
 * Removes the half-written output of a backup run that failed, answering with what is left rather
 * than throwing.
 *
 * A failed backup must not leave its file behind. The user picked a name, got an error, and then
 * found a 0 KB `.tachibk` where they picked it - which is the report issue #129 opened. Clearing it
 * is ordinary storage I/O, though, and it runs precisely when something else has just gone wrong: a
 * backup that has exhausted the heap can meet a `delete` that answers with another
 * [OutOfMemoryError]. So every operation here catches [Throwable] and not just [Exception], and
 * reports what it could not confirm. Replacing the failure the user asked about with a cleanup
 * failure would hide the real error behind a second one.
 *
 * @param delete removes the output; `false` means the removal was refused.
 * @param exists reports whether the output is still there once [delete] has answered. A provider
 *   that answers `false` is believed: the file is gone, whatever the delete claimed.
 * @param location names the output for the failure message; it may itself fail.
 */
fun removeIncompleteBackupOutput(
    delete: () -> Boolean,
    exists: () -> Boolean,
    location: () -> String,
): IncompleteOutputCleanup {
    val removed = try {
        delete()
    } catch (cleanupError: Throwable) {
        return IncompleteOutputCleanup.StillPresent(
            reason = "the removal failed: ${describe(cleanupError)}",
            location = locationOrUnknown(location),
        )
    }
    if (removed) return IncompleteOutputCleanup.Gone

    val stillThere = try {
        exists()
    } catch (cleanupError: Throwable) {
        return IncompleteOutputCleanup.StillPresent(
            reason = "the removal could not be confirmed: ${describe(cleanupError)}",
            location = locationOrUnknown(location),
        )
    }
    if (!stillThere) return IncompleteOutputCleanup.Gone

    return IncompleteOutputCleanup.StillPresent(
        reason = "the delete was refused",
        location = locationOrUnknown(location),
    )
}

/**
 * The failure the caller hears once the incomplete output is gone, or once it is known to be
 * unremovable.
 *
 * An output that cannot be removed is reported in its own right, because a leftover file is
 * something the user can act on and the failure that produced it is not. The original failure is
 * kept as the cause so it is not lost on the way.
 */
fun incompleteOutputFailure(cleanup: IncompleteOutputCleanup, reported: Throwable): Throwable =
    when (cleanup) {
        IncompleteOutputCleanup.Gone -> reported
        is IncompleteOutputCleanup.StillPresent -> IOException(
            "Backup creation failed and incomplete output could not be removed " +
                "(${cleanup.reason}): ${cleanup.location}",
            reported,
        )
    }

private fun describe(error: Throwable): String = error.toString()

/**
 * Names the output for the failure message, and answers with a placeholder rather than throwing.
 *
 * The location is only ever read while reporting a failure, and a heap that just ran out can throw
 * from a `toString`. A failure message without a path is still worth reporting.
 */
private fun locationOrUnknown(location: () -> String): String = try {
    location()
} catch (_: Throwable) {
    "<unknown output location>"
}
