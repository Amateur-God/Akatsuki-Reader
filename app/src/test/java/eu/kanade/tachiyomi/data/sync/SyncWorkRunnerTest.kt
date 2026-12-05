package eu.kanade.tachiyomi.data.sync

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class SyncWorkRunnerTest {

    @Test
    fun `successful sync does not invoke the failure handler`() = runTest {
        var workCalls = 0
        val failures = mutableListOf<Throwable>()

        runSyncWork(
            work = { workCalls++ },
            onFailure = failures::add,
        )

        workCalls shouldBe 1
        failures shouldBe emptyList()
    }

    @Test
    fun `ordinary sync exception reaches the existing failure handler`() = runTest {
        val expected = java.io.IOException("server unavailable")
        val failures = mutableListOf<Throwable>()

        runSyncWork(
            work = { throw expected },
            onFailure = failures::add,
        )

        failures shouldBe listOf(expected)
    }

    @Test
    fun `out of memory while creating a sync backup does not escape the worker`() = runTest {
        val expected = OutOfMemoryError("backup allocation failed")
        val failures = mutableListOf<Throwable>()

        runSyncWork(
            work = { throw expected },
            onFailure = failures::add,
        )

        failures shouldBe listOf(expected)
    }

    @Test
    fun `out of memory in a child coroutine does not escape the worker`() = runTest {
        val expected = OutOfMemoryError("child backup allocation failed")
        val failures = mutableListOf<Throwable>()

        runSyncWork(
            work = {
                coroutineScope {
                    launch(Dispatchers.Default) {
                        throw expected
                    }
                }
            },
            onFailure = failures::add,
        )

        failures shouldBe listOf(expected)
    }

    @Test
    fun `unrelated fatal errors still escape`() = runTest {
        val expected = LinkageError("native library mismatch")
        val failures = mutableListOf<Throwable>()

        var escaped: Throwable? = null
        try {
            runSyncWork(
                work = { throw expected },
                onFailure = failures::add,
            )
        } catch (error: Throwable) {
            escaped = error
        }

        escaped shouldBe expected
        failures shouldBe emptyList()
    }
}
