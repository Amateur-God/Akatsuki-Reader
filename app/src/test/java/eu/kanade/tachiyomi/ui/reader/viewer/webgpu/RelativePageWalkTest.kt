package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Execution(ExecutionMode.CONCURRENT)
class RelativePageWalkTest {
    private data class Page(val index: Int)

    private class Document(size: Int) {
        private val pages = List(size) { Page(it) }
        var steps = 0
            private set

        val anchor: Page get() = pages[40]

        fun step(page: Page, direction: Int): Page? {
            steps++
            return pages.getOrNull(page.index + direction)
        }
    }

    @Test
    fun `one continuous frame does linear rather than quadratic navigation`() {
        val document = Document(100)
        val walk = RelativePageWalk<Page>()

        ((0..24) + (0..24)).forEach { index ->
            walk.resolve(index, document.anchor, document::step)?.index shouldBe 40 + index
        }

        document.steps shouldBe 24
    }

    @Test
    fun `an unchanged later frame performs no linked-page steps`() {
        val document = Document(100)
        val walk = RelativePageWalk<Page>()

        repeat(3) {
            ((0..24) + (0..24)).forEach { index -> walk.resolve(index, document.anchor, document::step) }
        }

        document.steps shouldBe 24
    }

    @Test
    fun `an unchanged later frame validates only the anchor and requested hits`() {
        val document = VersionedDocument(100)
        val walk = RelativePageWalk<Page>()
        val requests = (0..24) + (0..24)
        requests.forEach { index ->
            walk.resolve(index, document.anchor, document::step, document::isValid)
        }
        val validationsAfterWarmup = document.validations

        requests.forEach { index ->
            walk.resolve(index, document.anchor, document::step, document::isValid)
        }

        // Two index-zero requests return after anchor validation, so they do not need a second hit check.
        (document.validations - validationsAfterWarmup) shouldBe 2 * requests.count { it != 0 } + 2
        document.steps shouldBe 24
    }

    @Test
    fun `forward and backward lookups retain exact identities`() {
        val document = Document(100)
        val walk = RelativePageWalk<Page>()

        walk.resolve(-4, document.anchor, document::step)?.index shouldBe 36
        walk.resolve(5, document.anchor, document::step)?.index shouldBe 45
        walk.resolve(-4, document.anchor, document::step)?.index shouldBe 36
        document.steps shouldBe 9
    }

    @Test
    fun `a missing neighbour is not cached as terminal`() {
        val document = Document(42)
        val walk = RelativePageWalk<Page>()

        walk.resolve(3, document.anchor, document::step) shouldBe null
        walk.resolve(3, document.anchor, document::step) shouldBe null

        // Each attempt reaches the real edge again; null did not become a permanent answer.
        document.steps shouldBe 3
    }

    @Test
    fun `changing anchors invalidates the previous chain`() {
        val document = Document(100)
        val walk = RelativePageWalk<Page>()
        walk.resolve(4, document.anchor, document::step)?.index shouldBe 44
        val other = Page(7)

        walk.resolve(0, other, document::step) shouldBe other
        walk.resolve(1, other, document::step)?.index shouldBe 8
        walk.resolve(-1, other, document::step)?.index shouldBe 6
    }

    @Test
    fun `a large jump leaves a bounded chain and remains correct`() {
        val document = Document(200)
        val walk = RelativePageWalk<Page>()

        walk.resolve(100, document.anchor, document::step)?.index shouldBe 140
        val stepsAfterFirstJump = document.steps
        walk.resolve(100, document.anchor, document::step)?.index shouldBe 140
        document.steps shouldBe stepsAfterFirstJump
        walk.resolve(-20, document.anchor, document::step)?.index shouldBe 20
    }

    private class VersionedDocument(size: Int) {
        private val live = mutableMapOf<Int, Page>()
        var generation = 0
        var steps = 0
            private set
        var validations = 0
            private set

        init {
            repeat(size) { index -> live[index] = Page(index) }
        }

        val anchor: Page get() = live.getValue(40)

        fun step(page: Page, direction: Int): Page? {
            steps++
            val index = page.index + direction
            return live[index] ?: Page(index).also { live[index] = it }
        }

        fun evict(index: Int) {
            live.remove(index)
        }

        fun isValid(page: Page): Boolean {
            validations++
            return live[page.index] === page
        }
    }

    @Test
    fun `an evicted cached shell is rebuilt instead of returned destroyed`() {
        val document = VersionedDocument(100)
        val walk = RelativePageWalk<Page>()
        val first = walk.resolve(4, document.anchor, document::step, document::isValid)!!
        document.evict(first.index)

        val replacement = walk.resolve(4, document.anchor, document::step, document::isValid)!!

        (replacement !== first) shouldBe true
        replacement.index shouldBe first.index
    }

    @Test
    fun `an invalid anchor is never returned`() {
        val document = VersionedDocument(100)
        val walk = RelativePageWalk<Page>()
        val staleAnchor = document.anchor
        document.evict(staleAnchor.index)

        walk.resolve(0, staleAnchor, document::step, document::isValid) shouldBe null
        val liveAnchor = document.step(staleAnchor, 0)!!
        walk.resolve(0, liveAnchor, document::step, document::isValid) shouldBe liveAnchor
    }

    @Test
    fun `resolveAndUse holds the page-cache lock through composition`() {
        val document = VersionedDocument(100)
        val sharedLock = Any()
        val walk = RelativePageWalk<Page>(sharedLock)
        val executor = Executors.newFixedThreadPool(2)
        val composing = CountDownLatch(1)
        val finishComposition = CountDownLatch(1)
        val evictionAttempted = CountDownLatch(1)
        try {
            val resolved = executor.submit<Boolean> {
                walk.resolveAndUse(4, document.anchor, document::step, document::isValid) { page ->
                    composing.countDown()
                    finishComposition.await(2, TimeUnit.SECONDS)
                    document.isValid(page)
                }
            }
            composing.await(2, TimeUnit.SECONDS) shouldBe true
            val evictor = executor.submit {
                evictionAttempted.countDown()
                synchronized(sharedLock) { document.evict(44) }
            }
            evictionAttempted.await(2, TimeUnit.SECONDS) shouldBe true
            evictor.isDone shouldBe false

            finishComposition.countDown()
            resolved.get(2, TimeUnit.SECONDS) shouldBe true
            evictor.get(2, TimeUnit.SECONDS)
            walk.resolve(4, document.anchor, document::step, document::isValid)?.index shouldBe 44
        } finally {
            finishComposition.countDown()
            executor.shutdownNow()
        }
    }
}
