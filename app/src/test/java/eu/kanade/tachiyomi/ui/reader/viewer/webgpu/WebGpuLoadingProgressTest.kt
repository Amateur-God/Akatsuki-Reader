package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuLoadingProgressTest {

    @Test
    fun `rapid source ticks collapse to a live tail rather than one recomposition each`() = runTest {
        val values = flow {
            repeat(101) { value ->
                emit(value)
                delay(1)
            }
        }.forLoadingProgress().toList()

        values.shouldNotBeEmpty()
        values.size shouldBeLessThan 10
        values.last() shouldBe 100
    }

    @Test
    fun `an already complete flow still publishes its final value`() = runTest {
        val values = flow {
            emit(0)
            emit(100)
        }.forLoadingProgress().toList()

        values.shouldNotBeEmpty()
        values.last() shouldBe 100
    }
}
