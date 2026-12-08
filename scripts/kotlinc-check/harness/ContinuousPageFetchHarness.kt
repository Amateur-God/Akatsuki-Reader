import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.RelativePageWalk
import java.io.File

private data class FakePage(val index: Int)

private open class FakeDocument(size: Int) {
    protected val pages = List(size) { FakePage(it) }
    var navigationSteps = 0
        private set
    var validationSteps = 0
        private set

    fun step(page: FakePage, direction: Int): FakePage? {
        navigationSteps++
        return pages.getOrNull(page.index + direction)
    }

    fun anchor(): FakePage = pages[40]

    fun isValid(page: FakePage): Boolean {
        validationSteps++
        return pages[page.index] === page
    }
}

private class VersionedDocument(size: Int) {
    private val live = mutableMapOf<Int, FakePage>()

    init {
        repeat(size) { index -> live[index] = FakePage(index) }
    }

    val anchor: FakePage get() = live.getValue(40)

    fun step(page: FakePage, direction: Int): FakePage? {
        val index = page.index + direction
        return live[index] ?: FakePage(index).also { live[index] = it }
    }

    fun evict(index: Int) {
        live.remove(index)
    }

    fun isValid(page: FakePage): Boolean = live[page.index] === page
}

private fun check(label: String, condition: Boolean) {
    if (!condition) throw AssertionError(label)
    println("ok: $label")
}

fun main() {
    // Current continuous capture: maxScrollY and the visible-page walk each request 0..24.
    // Restarting at the anchor for every request costs 2 * sum(0..24) = 600 linked-page steps.
    val requests = (0..24) + (0..24)

    val firstFrameDocument = FakeDocument(100)
    val walk = RelativePageWalk<FakePage>()
    requests.forEach { index ->
        check("page $index resolves", walk.resolve(index, firstFrameDocument.anchor(), firstFrameDocument::step) != null)
    }
    println("first continuous render-pair navigation steps: ${firstFrameDocument.navigationSteps}")
    check(
        "the two render walks resolve in linear work, not 600 steps",
        firstFrameDocument.navigationSteps <= 24,
    )

    val secondFrameDocument = FakeDocument(100)
    val secondWalk = RelativePageWalk<FakePage>()
    requests.forEach { index ->
        secondWalk.resolve(index, secondFrameDocument.anchor(), secondFrameDocument::step, secondFrameDocument::isValid)
    }
    val validationsAfterWarmup = secondFrameDocument.validationSteps
    requests.forEach { index ->
        secondWalk.resolve(index, secondFrameDocument.anchor(), secondFrameDocument::step, secondFrameDocument::isValid)
    }
    val unchangedFrameValidations = secondFrameDocument.validationSteps - validationsAfterWarmup
    println("two identical continuous render-pairs navigation steps: ${secondFrameDocument.navigationSteps}")
    println("unchanged continuous render-pair cache validations: $unchangedFrameValidations")
    check(
        "an unchanged second render-pair does no linked-page navigation",
        secondFrameDocument.navigationSteps <= 24,
    )
    check(
        "an unchanged render-pair validates only the anchor and requested cache hits",
        unchangedFrameValidations <= 2 * requests.size,
    )

    val document = FakeDocument(100)
    val mixed = RelativePageWalk<FakePage>()
    check("backward page resolves", mixed.resolve(-3, document.anchor(), document::step)?.index == 37)
    check("forward page resolves", mixed.resolve(4, document.anchor(), document::step)?.index == 44)
    check("backward remains exact after forward", mixed.resolve(-3, document.anchor(), document::step)?.index == 37)
    check("past-end page is absent", mixed.resolve(60, document.anchor(), document::step) == null)
    check("past-end absence can be retried", mixed.resolve(60, document.anchor(), document::step) == null)
    val other = FakePage(7)
    check("a new anchor is returned directly", mixed.resolve(0, other, document::step) === other)
    check("a new anchor invalidates old relative pages", mixed.resolve(1, other, document::step)?.index == 8)

    val jumpingDocument = FakeDocument(200)
    val jumping = RelativePageWalk<FakePage>()
    check("a large jump resolves", jumping.resolve(100, jumpingDocument.anchor(), jumpingDocument::step) != null)
    val firstJumpSteps = jumpingDocument.navigationSteps
    check("an unchanged large jump is cached", jumping.resolve(100, jumpingDocument.anchor(), jumpingDocument::step) != null)
    check("an unchanged large jump does not navigate again", jumpingDocument.navigationSteps == firstJumpSteps)

    val versioned = VersionedDocument(100)
    val validating = RelativePageWalk<FakePage>()
    val stale = validating.resolve(4, versioned.anchor, versioned::step, versioned::isValid)!!
    versioned.evict(stale.index)
    val replacement = validating.resolve(4, versioned.anchor, versioned::step, versioned::isValid)!!
    check("an evicted shell is never returned from the walk cache", replacement !== stale)
    check("the live replacement has the same logical page index", replacement.index == stale.index)
    val staleAnchor = versioned.anchor
    versioned.evict(staleAnchor.index)
    check("a destroyed anchor is not returned", validating.resolve(0, staleAnchor, versioned::step, versioned::isValid) == null)
    val newAnchor = versioned.step(staleAnchor, 0)!!
    check("a live anchor starts a fresh chain", validating.resolve(0, newAnchor, versioned::step, versioned::isValid) === newAnchor)

    val integration = File(
        "app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/WebGpuViewer.kt",
    ).readText()
    val fetch = integration.substringAfter("fetchPage = fetch@{ index ->").substringBefore("onTap = { offset ->")
    check("continuous production fetch resolves and composes atomically", "continuousPageWalk.resolveAndUse" in fetch)
    check("continuous cached hits check page-cache identity", "isValid = ::pageInCache" in fetch)
    check("the walk shares the viewer's page-cache lock", "RelativePageWalk<ViewerPage>(lock)" in integration)
    check("paged production fetch retains its canonical branch", "repeat(abs(index))" in fetch)
}
