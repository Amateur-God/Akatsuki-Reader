package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class PriorityDecodeQueueTest {
    private class Page(val name: String)

    @Test
    fun `identical reoffer does not churn demand order or duplicate the page`() {
        val queue = PriorityDecodeQueue<Page> { it.name }
        val first = Page("first")
        val second = Page("second")
        queue.enqueue(first, 800, lifoTies = true)
        queue.enqueue(second, 800, lifoTies = true)
        queue.enqueue(first, 800, lifoTies = true)

        queue.pop() shouldBe second
        queue.pop() shouldBe first
        queue.isEmpty() shouldBe true
    }

    @Test
    fun `genuine priority changes reorder competing entries without duplication`() {
        val queue = PriorityDecodeQueue<Page> { it.name }
        val moving = Page("moving")
        val other = Page("other")
        queue.enqueue(moving, 900, lifoTies = true)
        queue.enqueue(other, 800, lifoTies = true)
        queue.enqueue(moving, 729, lifoTies = false)

        queue.size shouldBe 2
        queue.pop() shouldBe other
        queue.pop() shouldBe moving
        queue.isEmpty() shouldBe true
    }
}
