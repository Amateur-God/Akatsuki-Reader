package eu.kanade.tachiyomi.data.library

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class LibraryUpdateSchedulerTest {

    @Test
    fun `entries from one source are serial and stay in queue order`() = runTest {
        var active = 0
        var maxActive = 0
        val completed = mutableListOf<Int>()

        updateLibraryEntries(listOf(listOf(1, 2, 3)), parallelism = 5) { entry ->
            active++
            maxActive = maxOf(maxActive, active)
            delay(100)
            completed += entry
            active--
        }

        maxActive shouldBe 1
        completed shouldBe listOf(1, 2, 3)
    }

    @Test
    fun `different sources still update in parallel`() = runTest {
        var active = 0
        var maxActive = 0

        updateLibraryEntries(listOf(listOf("A1", "A2"), listOf("B1", "B2")), parallelism = 5) {
            active++
            maxActive = maxOf(maxActive, active)
            delay(100)
            active--
        }

        maxActive shouldBe 2
    }

    @Test
    fun `parallelism bounds concurrent sources rather than flattening their entries`() = runTest {
        var active = 0
        var maxActive = 0
        val groups = (1..7).map { source -> listOf(source) }

        updateLibraryEntries(groups, parallelism = 3) {
            active++
            maxActive = maxOf(maxActive, active)
            delay(100)
            active--
        }

        maxActive shouldBe 3
    }

    @Test
    fun `empty groups do no work`() = runTest {
        var calls = 0

        updateLibraryEntries(listOf(emptyList<Int>(), emptyList()), parallelism = 5) {
            calls++
        }

        calls shouldBe 0
    }
}
