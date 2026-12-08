package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuContinuousProgressTest {
    private data class Page(val chapterId: Long, val index: Int, val totalPages: Int)

    private class Fixture {
        val progress = WebGpuContinuousProgress<Page> { first, second -> first.chapterId == second.chapterId }
        val reports = mutableListOf<Page>()

        fun update(current: Page?, readThrough: Page?, changed: Boolean = true) {
            progress.update(current, readThrough, changed, reports::add)
        }
    }

    @Test
    fun `forward chapter entry resets immediately and rejects stale read through`() {
        val fixture = Fixture()
        val oldLast = Page(1, 2, 3)
        val newFirst = Page(2, 0, 5)
        fixture.update(oldLast, oldLast)
        fixture.reports.clear()

        fixture.update(current = newFirst, readThrough = oldLast)

        fixture.reports shouldBe listOf(newFirst)
    }

    @Test
    fun `forward chapter entry then advances with new chapter page information`() {
        val fixture = Fixture()
        val oldLast = Page(1, 2, 3)
        val newFirst = Page(2, 0, 5)
        val newSecond = Page(2, 1, 5)
        fixture.update(oldLast, oldLast)
        fixture.reports.clear()

        fixture.update(current = newFirst, readThrough = oldLast)
        fixture.update(current = newFirst, readThrough = newFirst)
        fixture.update(current = newSecond, readThrough = newFirst, changed = false)
        fixture.update(current = newSecond, readThrough = newSecond)

        fixture.reports shouldBe listOf(newFirst, newSecond)
    }

    @Test
    fun `backward chapter entry selects previous last page and rejects stale read through`() {
        val fixture = Fixture()
        val oldLast = Page(1, 2, 3)
        val newFirst = Page(2, 0, 5)
        fixture.update(newFirst, newFirst)
        fixture.reports.clear()

        fixture.update(current = oldLast, readThrough = newFirst)

        fixture.reports shouldBe listOf(oldLast)
    }

    @Test
    fun `ordinary page progress keeps read through rather than the anchor`() {
        val fixture = Fixture()
        val first = Page(1, 0, 3)
        val second = Page(1, 1, 3)
        fixture.update(first, first)
        fixture.reports.clear()

        fixture.update(current = second, readThrough = first, changed = false)
        fixture.reports shouldBe emptyList()

        fixture.update(current = second, readThrough = second)
        fixture.reports shouldBe listOf(second)
    }

    @Test
    fun `explicit move reset rejects an older chapter viewport`() {
        val fixture = Fixture()
        val oldLast = Page(1, 2, 3)
        val jumpTarget = Page(2, 3, 5)
        fixture.update(oldLast, oldLast)
        fixture.reports.clear()

        fixture.progress.reset(jumpTarget)
        fixture.update(current = jumpTarget, readThrough = oldLast)

        fixture.reports shouldBe emptyList()
    }
}
