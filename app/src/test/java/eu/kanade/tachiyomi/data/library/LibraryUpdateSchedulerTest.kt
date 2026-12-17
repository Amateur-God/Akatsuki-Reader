package eu.kanade.tachiyomi.data.library

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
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

    @Test
    fun `one source overlaps its entries up to its own allowance`() = runTest {
        var active = 0
        var maxActive = 0

        updateLibraryEntries(
            sourceGroups = listOf(listOf(1, 2, 3, 4)),
            parallelism = 5,
            perSourceParallelism = 2,
        ) {
            active++
            maxActive = maxOf(maxActive, active)
            delay(100)
            active--
        }

        maxActive shouldBe 2
    }

    @Test
    fun `the global bound still holds when sources may overlap their own entries`() = runTest {
        var active = 0
        var maxActive = 0

        updateLibraryEntries(
            sourceGroups = (1..4).map { source -> listOf("$source-a", "$source-b") },
            parallelism = 3,
            perSourceParallelism = 2,
        ) {
            active++
            maxActive = maxOf(maxActive, active)
            delay(100)
            active--
        }

        maxActive shouldBe 3
    }

    @Test
    fun `a per-source allowance above the global one is capped by the global one`() = runTest {
        var active = 0
        var maxActive = 0

        updateLibraryEntries(
            sourceGroups = listOf((1..6).toList()),
            parallelism = 2,
            perSourceParallelism = 4,
        ) {
            active++
            maxActive = maxOf(maxActive, active)
            delay(100)
            active--
        }

        maxActive shouldBe 2
    }

    @Test
    fun `a large source does not make a small one wait for its whole chain`() = runTest {
        val completed = mutableListOf<String>()

        updateLibraryEntries(
            sourceGroups = listOf(listOf("A1", "A2", "A3"), listOf("B1")),
            parallelism = 1,
        ) { entry ->
            delay(100)
            completed += entry
        }

        // One permit overall, released between entries: B gets the next one instead of waiting
        // for every A. Before this, the permit covered a whole source and B came last (#181).
        completed shouldBe listOf("A1", "B1", "A2", "A3")
    }

    @Test
    fun `a per-source allowance of zero is rejected`() = runTest {
        val result = runCatching {
            updateLibraryEntries(listOf(listOf(1)), parallelism = 5, perSourceParallelism = 0) {}
        }

        result.exceptionOrNull().shouldBeInstanceOf<IllegalArgumentException>()
    }
}
