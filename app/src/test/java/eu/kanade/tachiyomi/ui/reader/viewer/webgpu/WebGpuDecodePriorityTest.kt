package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuDecodePriorityTest {
    private fun distance(
        pageChapterId: Long?,
        pageIndex: Int,
        currentSize: Int? = 20,
        prevSize: Int? = 12,
    ): Int? = crossChapterDecodeDistance(
        currentChapterId = 1L,
        currentIndex = 15,
        currentChapterSize = currentSize,
        pageChapterId = pageChapterId,
        pageIndex = pageIndex,
        nextChapterId = 2L,
        prevChapterId = 0L,
        prevChapterSize = prevSize,
    )

    @Test
    fun `same chapter keeps the plain index distance`() {
        distance(1L, 16) shouldBe 1
        distance(1L, 5) shouldBe -10
    }

    @Test
    fun `the next chapter continues the distance across the seam`() {
        // Five pages are left in this chapter, so its first page is five steps ahead.
        distance(2L, 0) shouldBe 5
        distance(2L, 3) shouldBe 8
    }

    @Test
    fun `the previous chapter continues the distance behind`() {
        distance(0L, 11) shouldBe -16
        distance(0L, 0) shouldBe -27
    }

    @Test
    fun `an unrelated chapter has no measurable distance`() {
        distance(9L, 0) shouldBe null
    }

    @Test
    fun `unknown chapter sizes degrade to adjacent rather than unrelated`() {
        distance(2L, 3, currentSize = null) shouldBe 4
        distance(0L, 3, prevSize = null) shouldBe null
    }

    @Test
    fun `entering a chapter outranks a page far behind`() {
        val entering = decodePriorityFor(
            isCurrent = false,
            isOnScreen = false,
            rendererDemanded = false,
            distance = distance(2L, 0),
            scrollDirection = 1,
        )
        val farBehind = decodePriorityFor(
            isCurrent = false,
            isOnScreen = false,
            rendererDemanded = false,
            distance = -64,
            scrollDirection = 1,
        )
        (entering > farBehind) shouldBe true
        // Without the cross-chapter measurement it would fall below, which is the regression.
        (DECODE_PRIORITY_OTHER < farBehind) shouldBe true
    }
}
