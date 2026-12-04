package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class PageListWatchTest {

    @Test
    fun `an unwatched trio of versions is the unseen sentinel`() {
        val watch = PageListWatch()
        watch.isUnchanged(intArrayOf(-1, -1, -1)) shouldBe true
        watch.isUnchanged(intArrayOf(0, 0, 0)) shouldBe false
    }

    @Test
    fun `the comparison is by content, not by array identity`() {
        val watch = PageListWatch()
        watch.reset(intArrayOf(3, 4, 5))
        watch.isUnchanged(intArrayOf(3, 4, 5)) shouldBe true
        watch.isUnchanged(intArrayOf(3, 4, 5)) shouldBe true
    }

    @Test
    fun `one moved slot is enough to report a change`() {
        val watch = PageListWatch()
        watch.reset(intArrayOf(1, 2, 3))
        watch.isUnchanged(intArrayOf(9, 2, 3)) shouldBe false
        watch.isUnchanged(intArrayOf(1, 9, 3)) shouldBe false
        watch.isUnchanged(intArrayOf(1, 2, 9)) shouldBe false
    }

    @Test
    fun `reset moves the watch forward`() {
        val watch = PageListWatch()
        watch.reset(intArrayOf(1, 1, 1))
        watch.reset(intArrayOf(2, 2, 2))
        watch.isUnchanged(intArrayOf(2, 2, 2)) shouldBe true
        watch.isUnchanged(intArrayOf(1, 1, 1)) shouldBe false
    }

    @Test
    fun `a differently sized snapshot never compares equal`() {
        val watch = PageListWatch()
        watch.reset(intArrayOf(1, 2, 3))
        watch.isUnchanged(intArrayOf(1, 2)) shouldBe false
        watch.isUnchanged(intArrayOf(1, 2, 3, 4)) shouldBe false
    }
}
