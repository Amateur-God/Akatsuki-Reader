package eu.kanade.tachiyomi.data.backup.create

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.IOException

/**
 * The policy the backup write uses to decide which failure to report.
 *
 * The rule it pins down: an [OutOfMemoryError] - the one failure this path is likely to meet on a
 * large library with custom covers - is reported as an [IOException] so the half-written output
 * is removed and the failure reaches the caller as a backup error. Every other throwable passes
 * through untouched, because presenting any other failure as something it is not would hide it.
 */
@Execution(ExecutionMode.CONCURRENT)
class BackupFailurePolicyTest {

    @Test
    fun `an out of memory error is reported as an IOException that keeps its cause`() {
        val oom = OutOfMemoryError("Java heap space")

        val reported = BackupFailurePolicy.reportedFailure(oom)

        reported.shouldBeInstanceOf<IOException>()
        reported.cause shouldBe oom
    }

    @Test
    fun `an out of memory error raised as any subtype is reported as an IOException`() {
        val oom = OutOfMemoryError("unable to create native thread")

        BackupFailurePolicy.reportedFailure(oom).shouldBeInstanceOf<IOException>()
    }

    @Test
    fun `an ordinary exception is reported unchanged`() {
        val failure = IOException("disk full")

        BackupFailurePolicy.reportedFailure(failure) shouldBe failure
    }

    @Test
    fun `an unrelated error is not relabelled`() {
        // A StackOverflowError means the code is broken, not that the backup failed. Reporting it
        // as an IOException would send the user chasing their storage instead of a bug.
        val error = StackOverflowError("too deep")

        BackupFailurePolicy.reportedFailure(error) shouldBe error
    }

    @Test
    fun `the reported failure is never null`() {
        BackupFailurePolicy.reportedFailure(OutOfMemoryError()) shouldNotBe null
    }
}
