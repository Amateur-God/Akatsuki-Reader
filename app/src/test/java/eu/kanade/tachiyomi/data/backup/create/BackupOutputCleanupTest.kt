package eu.kanade.tachiyomi.data.backup.create

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.IOException

/**
 * The atomic-write half of issue #129.
 *
 * A failed backup must not leave its file behind, because the file the user finds is a 0 KB
 * `.tachibk` in the place they chose and the error they already saw does not explain it. But the
 * removal runs while something else has just gone wrong - the reported failure was an
 * [OutOfMemoryError] - and the three storage operations can each fail again, so what a user is
 * told has to survive that. The rules pinned here: a removed output leaves the original failure
 * alone, a delete that answers but leaves the file behind is reported as its own failure that says
 * where the file is, and a cleanup failure never replaces the failure the user asked about.
 */
@Execution(ExecutionMode.CONCURRENT)
class BackupOutputCleanupTest {

    /**
     * Stands in for the document provider the backup wrote to. Counts the questions a cleanup asks
     * of it, so "was it asked again after it already answered" is assertable.
     */
    private class FakeOutput(
        private val deleteAnswer: Boolean = true,
        private val deleteFailure: Throwable? = null,
        private val existsAnswer: Boolean = false,
        private val existsFailure: Throwable? = null,
    ) {
        var deleteCalls = 0
            private set
        var existsCalls = 0
            private set

        fun delete(): Boolean {
            deleteCalls++
            deleteFailure?.let { throw it }
            return deleteAnswer
        }

        fun exists(): Boolean {
            existsCalls++
            existsFailure?.let { throw it }
            return existsAnswer
        }

        val location: String = "content://com.android.externalstorage/backups/app.houri_2026-12-08_21-17.tachibk"
    }

    private val reported = IOException("Not enough memory to create this backup", OutOfMemoryError("heap space"))

    private fun cleanupOf(output: FakeOutput) = removeIncompleteBackupOutput(
        delete = output::delete,
        exists = output::exists,
        location = { output.location },
    )

    @Test
    fun `a removed output leaves the failure the user asked about untouched`() {
        val output = FakeOutput(deleteAnswer = true)

        cleanupOf(output) shouldBe IncompleteOutputCleanup.Gone
        incompleteOutputFailure(IncompleteOutputCleanup.Gone, reported) shouldBe reported
    }

    @Test
    fun `a successful delete is not followed by a second question about the file`() {
        val output = FakeOutput(deleteAnswer = true)

        cleanupOf(output)

        output.existsCalls shouldBe 0
    }

    @Test
    fun `a refused delete that did remove the file is believed and the original failure stands`() {
        // Some providers answer `false` from a delete that worked. Believing them is what keeps a
        // successful cleanup from being reported as a leftover file.
        val output = FakeOutput(deleteAnswer = false, existsAnswer = false)

        cleanupOf(output) shouldBe IncompleteOutputCleanup.Gone
        incompleteOutputFailure(cleanupOf(output), reported) shouldBe reported
    }

    @Test
    fun `a refused delete that leaves the file reports the leftover file instead`() {
        val output = FakeOutput(deleteAnswer = false, existsAnswer = true)

        val cleanup = cleanupOf(output)

        val failure = incompleteOutputFailure(cleanup, reported)
        failure.shouldBeInstanceOf<IOException>()
        failure.message shouldContain output.location
        failure.cause shouldBe reported
    }

    @Test
    fun `the leftover message says the delete was refused so a reader knows what to look for`() {
        val output = FakeOutput(deleteAnswer = false, existsAnswer = true)

        val failure = incompleteOutputFailure(cleanupOf(output), reported)

        failure.message shouldContain "the delete was refused"
    }

    @Test
    fun `a delete that throws is reported as a leftover file and never as the cleanup error`() {
        val cleanupError = IOException("provider closed")
        val output = FakeOutput(deleteFailure = cleanupError)

        val cleanup = cleanupOf(output)

        val failure = incompleteOutputFailure(cleanup, reported)
        failure.shouldBeInstanceOf<IOException>()
        failure.message shouldContain output.location
        failure.cause shouldBe reported
        // The cleanup failure is named, so it is diagnosable, but it is not what the user hears.
        failure shouldNotBe cleanupError
    }

    @Test
    fun `a delete that throws after the heap ran out is still reported as a leftover file`() {
        // The reported failure was an OutOfMemoryError, and a heap that just ran out can answer a
        // delete with another one. Catching Throwable here rather than Exception is what stops that
        // from replacing the backup failure with a second, unrelated one.
        val output = FakeOutput(deleteFailure = OutOfMemoryError("Java heap space"))

        val failure = incompleteOutputFailure(cleanupOf(output), reported)

        failure.shouldBeInstanceOf<IOException>()
        failure.message shouldContain output.location
        failure.message shouldContain "OutOfMemoryError"
        failure.cause shouldBe reported
    }

    @Test
    fun `a delete that throws is not asked a second question`() {
        val output = FakeOutput(deleteFailure = IOException("provider closed"))

        cleanupOf(output)

        output.existsCalls shouldBe 0
    }

    @Test
    fun `an exists check that throws is reported as a leftover file`() {
        val output = FakeOutput(deleteAnswer = false, existsFailure = IOException("permission revoked"))

        val failure = incompleteOutputFailure(cleanupOf(output), reported)

        failure.shouldBeInstanceOf<IOException>()
        failure.message shouldContain output.location
        failure.cause shouldBe reported
    }

    @Test
    fun `a location that cannot be read is named as unknown rather than thrown`() {
        val output = FakeOutput(deleteAnswer = false, existsAnswer = true)

        val cleanup = removeIncompleteBackupOutput(
            delete = output::delete,
            exists = output::exists,
            location = { throw IOException("provider closed") },
        )

        cleanup.shouldBeInstanceOf<IncompleteOutputCleanup.StillPresent>()
        cleanup.location shouldBe "<unknown output location>"
    }

    @Test
    fun `the reported failure is never null and always names where the file is`() {
        val output = FakeOutput(deleteAnswer = false, existsAnswer = true)

        val failure = incompleteOutputFailure(cleanupOf(output), reported)

        failure shouldNotBe null
        failure.message shouldContain output.location
    }
}
