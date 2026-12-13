package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NovelContinuousGrowthTest {

    @Test
    fun `repeated near-bottom probes do not append the same section twice`() = runTest {
        assertGrowthRace(forward = true)
    }

    @Test
    fun `repeated near-top probes do not prepend the same section twice`() = runTest {
        assertGrowthRace(forward = false)
    }

    private suspend fun assertGrowthRace(forward: Boolean) = coroutineScope {
        val scope = this
        val dom = mutableListOf(1)
        val pending = mutableListOf<Pair<Int, () -> Unit>>()
        var first = 1
        var last = 1
        var growthJob: Job? = null

        fun growWindow() {
            if (growthJob?.isActive == true) return
            val position = if (forward) last + 1 else first - 1
            growthJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                runNovelGrowthScript { onComplete ->
                    pending.add(
                        position to {
                            if (forward) {
                                last = position
                                dom.add(position)
                            } else {
                                first = position
                                dom.add(0, position)
                            }
                            onComplete()
                        },
                    )
                }
            }
        }

        // The first script has been queued, but its WebView callback has not run yet.
        growWindow()
        growWindow()

        val expectedPosition = if (forward) 2 else 0
        pending.map { it.first } shouldBe listOf(expectedPosition)

        pending.forEach { it.second() }
        yield()

        dom shouldBe if (forward) listOf(1, 2) else listOf(0, 1)
    }
}
