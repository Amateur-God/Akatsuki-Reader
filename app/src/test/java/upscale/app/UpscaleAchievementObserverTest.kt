package upscale.app

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import upscale.status.UpscaleStatusHub

@Execution(ExecutionMode.CONCURRENT)
class UpscaleAchievementObserverTest {

    private fun served(prefetched: Boolean, fromCache: Boolean) = UpscaleStatusHub.Event.Served(
        mangaId = 1L,
        chapterId = 2L,
        pageIndex = 3,
        backendId = "ort",
        modelId = "model",
        cacheKey = "key",
        elapsedMs = 0L,
        prefetched = prefetched,
        fromCache = fromCache,
    )

    @Test
    fun `a real inference counts`() {
        served(prefetched = false, fromCache = false).countsAsUpscale() shouldBe true
    }

    @Test
    fun `a cache hit does not count`() {
        served(prefetched = false, fromCache = true).countsAsUpscale() shouldBe false
    }

    @Test
    fun `a prefetched page does not count`() {
        served(prefetched = true, fromCache = false).countsAsUpscale() shouldBe false
    }
}
