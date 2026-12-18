import upscale.batch.BatchCaps
import upscale.batch.BatchGeometry
import upscale.batch.BatchPlanner
import upscale.batch.DownloadResume
import upscale.batch.DownloadScratch
import upscale.batch.PageBatch
import upscale.batch.PageGeometry

/**
 * Pure-JVM assertions over the download batching spine: the caps derived from the native
 * backend's limits, the packing rules, and the exact split arithmetic. No Android, no JNI.
 */
fun main() {
    var passed = 0
    fun check(name: String, condition: Boolean) {
        if (!condition) {
            System.err.println("FAIL: $name")
            kotlin.system.exitProcess(1)
        }
        passed++
    }

    fun page(index: Int, width: Int = 1000, height: Int = 450, bytes: Long = 1_000) =
        PageGeometry(index, width, height, bytes)

    fun withinCaps(batch: PageBatch, caps: BatchCaps): Boolean =
        batch.pages.size <= 1 ||
            (batch.width <= caps.maxWidth &&
                batch.totalHeight <= caps.maxHeight &&
                batch.totalPixels <= caps.maxPixels &&
                batch.totalBytes <= caps.maxBytes)

    // ---- caps mirror the JNI limits (8192 per side, 16 MP, on the native output) ----
    val caps2x = BatchCaps.forNativeScale(2, 30L * 1024 * 1024)
    check("2x caps halve the sides", caps2x.maxWidth == 4096 && caps2x.maxHeight == 4096)
    check("2x caps quarter the pixels", caps2x.maxPixels == 4L * 1024 * 1024)
    check("2x caps carry the byte budget", caps2x.maxBytes == 30L * 1024 * 1024)
    val caps4x = BatchCaps.forNativeScale(4, 1_000)
    check(
        "4x caps are a quarter of 2x again",
        caps4x.maxWidth == 2048 && caps4x.maxHeight == 2048 && caps4x.maxPixels == 1L * 1024 * 1024,
    )
    check(
        "a degenerate scale is clamped, not divided by zero",
        BatchCaps.forNativeScale(0, 0).maxPixels == 16L * 1024 * 1024,
    )

    // ---- packing ----
    val twelve = (0 until 12).map { page(it) }
    val packed = BatchPlanner.plan(twelve, caps2x)
    check(
        "every page lands in exactly one batch, in order",
        packed.flatMap { batch -> batch.pages.map { it.index } } == twelve.map { it.index },
    )
    check("no batch exceeds the caps", packed.all { withinCaps(it, caps2x) })
    check("the tail is rebalanced instead of being a stub", packed.map { it.pages.size } == listOf(6, 6))
    check(
        "balanced packing still fills each batch to the cap",
        BatchPlanner.plan((0 until 18).map { page(it) }, caps2x).map { it.pages.size } == listOf(9, 9),
    )

    check(
        "an exact fit is one batch",
        BatchPlanner.plan((0 until 9).map { page(it) }, caps2x).size == 1,
    )
    check("a single page is one batch", BatchPlanner.plan(listOf(page(0)), caps2x).single().pages.size == 1)
    check("empty input plans nothing", BatchPlanner.plan(emptyList(), caps2x).isEmpty())

    val alternating = (0 until 6).map { page(it, width = if (it % 2 == 0) 800 else 1200) }
    val alternatingBatches = BatchPlanner.plan(alternating, caps2x)
    check(
        "different widths never share a stitch",
        alternatingBatches.all { batch -> batch.pages.all { it.width == batch.width } },
    )
    check("a width change starts a new batch", alternatingBatches.size == 6)

    val overWide = BatchPlanner.plan(listOf(page(0, width = 5000), page(1), page(2)), caps2x)
    check("a page over the width cap is emitted alone", overWide.first().pages.map { it.index } == listOf(0))
    check(
        "the pages after an oversized one still pack",
        overWide.drop(1).flatMap { it.pages }.map { it.index } == listOf(1, 2),
    )

    val fourX = BatchPlanner.plan((0 until 4).map { page(it) }, caps4x)
    check("4x packs only two 1000x450 pages per batch", fourX.all { it.pages.size <= 2 })

    val byteTight = BatchCaps.forNativeScale(2, 2_500)
    val byBytes = BatchPlanner.plan((0 until 5).map { page(it) }, byteTight)
    check(
        "the byte cap splits a batch",
        byBytes.all { it.totalBytes <= byteTight.maxBytes || it.pages.size == 1 },
    )

    // ---- geometry: exact native-scale splits ----
    val slices = BatchGeometry.slices(twelve.take(3), nativeScale = 2)
    check("stitched height sums the pages", BatchGeometry.stitchedHeight(twelve.take(3)) == 1_350)
    check("slice offsets are exact prefix sums at native scale", slices.map { it.top } == listOf(0, 900, 1_800))
    check("slice heights are the pages at native scale", slices.map { it.height } == listOf(900, 900, 900))
    check("slice width is the page at native scale", slices.all { it.width == 2_000 })
    check(
        "slices cover the native output exactly",
        slices.last().top + slices.last().height == BatchGeometry.stitchedHeight(twelve.take(3)) * 2,
    )
    check(
        "a degenerate native scale still yields whole pages",
        BatchGeometry.slices(twelve.take(1), nativeScale = 0).single().height == 450,
    )

    // ---- resume: a stopped run continues only on matching content and settings ----
    val fingerprint = DownloadResume.fingerprint(
        containerLength = 4_000_000,
        containerLastModified = 1_700_000_000_000,
        entries = listOf("001.webp" to 75_000, "002.webp" to 76_000),
        identity = "realcugan-2x:2:2.0:CPU",
    )
    check(
        "the fingerprint is stable for the same chapter and settings",
        fingerprint == DownloadResume.fingerprint(
            4_000_000,
            1_700_000_000_000,
            listOf("001.webp" to 75_000, "002.webp" to 76_000),
            "realcugan-2x:2:2.0:CPU",
        ),
    )
    check(
        "a different model changes the fingerprint",
        fingerprint != DownloadResume.fingerprint(
            4_000_000,
            1_700_000_000_000,
            listOf("001.webp" to 75_000, "002.webp" to 76_000),
            "realesrgan-2x:4:2.0:CPU",
        ),
    )
    check(
        "re-downloaded content changes the fingerprint",
        fingerprint != DownloadResume.fingerprint(
            4_000_001,
            1_700_000_000_000,
            listOf("001.webp" to 75_000, "002.webp" to 76_000),
            "realcugan-2x:2:2.0:CPU",
        ),
    )
    val noMarker = DownloadResume.decide(null, fingerprint, setOf("001.webp"))
    check(
        "no marker wipes the scratch chapter",
        noMarker.wipe && !noMarker.anythingUpscaled && noMarker.resumed.isEmpty(),
    )
    val foreign = DownloadResume.decide(
        DownloadResume.marker("other", anythingUpscaled = true),
        fingerprint,
        setOf("001.webp"),
    )
    check(
        "a foreign marker wipes even when pages exist",
        foreign.wipe && !foreign.anythingUpscaled && foreign.resumed.isEmpty(),
    )
    val resumed = DownloadResume.decide(
        DownloadResume.marker(fingerprint, anythingUpscaled = true),
        fingerprint,
        setOf("001.webp", "002.webp"),
    )
    check(
        "a matching marker resumes the written pages",
        !resumed.wipe && resumed.resumed == setOf("001.webp", "002.webp"),
    )
    check("a matching marker keeps the upscaled claim", resumed.anythingUpscaled)
    val coldResume = DownloadResume.decide(
        DownloadResume.marker(fingerprint, anythingUpscaled = false),
        fingerprint,
        setOf("001.webp"),
    )
    check("a clean marker resumes without claiming an upscale", !coldResume.wipe && !coldResume.anythingUpscaled)
    val truncated = DownloadResume.decide(fingerprint, fingerprint, emptySet())
    check("a marker with no second line never claims an upscale", !truncated.wipe && !truncated.anythingUpscaled)
    val crlf = DownloadResume.decide("$fingerprint\r\n1\r\n", fingerprint, emptySet())
    check("a CRLF marker still reads its flag", crlf.anythingUpscaled)

    // A half-written page must never be resumed as if it were a finished one.
    check(
        "only complete scratch names are resumable",
        DownloadResume.completedNames(setOf("001.webp", "002.webp.part", ".upscale-resume")) ==
            setOf("001.webp", ".upscale-resume"),
    )
    check("a part file is identified by its suffix", DownloadScratch.isIncompleteName("002.webp.part"))
    check("a finished page is not", !DownloadScratch.isIncompleteName("002.webp"))
    check(
        "every scratch sibling is recognized as an artifact",
        listOf("Ch.1_upscale_tmp", "Ch.1_upscale_cbz_tmp", "Ch.1_upscale_old")
            .all { DownloadScratch.isArtifactName(it) },
    )
    check(
        "chapter content is not an artifact",
        listOf("Ch.1", "Ch.1.cbz").none { DownloadScratch.isArtifactName(it) },
    )

    // ---- scratch artifacts: every spelling of a chapter owns the same three siblings ----
    val artifacts = DownloadScratch.artifactNames(listOf("Ch.1", "Ch.1.cbz"))
    check(
        "every scratch artifact of every chapter spelling is enumerated",
        artifacts.containsAll(
            listOf(
                "Ch.1_upscale_tmp",
                "Ch.1_upscale_cbz_tmp",
                "Ch.1_upscale_old",
                "Ch.1.cbz_upscale_tmp",
                "Ch.1.cbz_upscale_cbz_tmp",
                "Ch.1.cbz_upscale_old",
            ),
        ),
    )
    check("the chapter itself is never an artifact", "Ch.1" !in artifacts && "Ch.1.cbz" !in artifacts)
    check(
        "blank names are ignored and duplicates collapse",
        DownloadScratch.artifactNames(listOf("", "Ch.1", "Ch.1")).size == 3,
    )

    // The provider refuses a non-empty directory in one call (the SAF behaviour behind the
    // stuck upscale), so deletion has to walk the tree instead of trusting a single delete().
    val root = FakeNode("chapter", isDirectory = true)
    val pageA = FakeNode("001.webp").also { root.add(it) }
    val pageB = FakeNode("002.webp").also { root.add(it) }
    val nested = FakeNode("nested", isDirectory = true).also { root.add(it) }
    FakeNode("003.webp").also { nested.add(it) }
    check(
        "a tree with content is deleted depth-first",
        DownloadScratch.deleteTree(root, { it.children.toList() }, { it.isDirectory }, { it.deleteOne() }),
    )
    check("the tree is empty afterwards", root.children.isEmpty() && nested.children.isEmpty())
    check("the leaves are gone", pageA.parent == null && pageB.parent == null)

    val loneFile = FakeNode("page.webp")
    check(
        "a single file deletes in one call",
        DownloadScratch.deleteTree(loneFile, { it.children.toList() }, { it.isDirectory }, { it.deleteOne() }),
    )
    val absent = FakeNode("absent")
    var attempts = 0
    check(
        "an already absent node reports failure without touching anything else",
        !DownloadScratch.deleteTree(absent, { it.children.toList() }, { it.isDirectory }) {
            attempts++
            false
        } && attempts == 1,
    )

    println("UpscaleBatchPlannerHarness: $passed assertions passed")
}

/**
 * Minimal stand-in for a provider-backed file: a non-empty directory cannot be deleted in one
 * call, exactly like the SAF document tree the downloads live on.
 */
private class FakeNode(
    val name: String,
    val isDirectory: Boolean = false,
    val children: MutableList<FakeNode> = mutableListOf(),
) {
    var parent: FakeNode? = null

    fun add(child: FakeNode) {
        children += child
        child.parent = this
    }

    fun deleteOne(): Boolean {
        if (isDirectory && children.isNotEmpty()) return false
        parent?.children?.remove(this)
        parent = null
        children.clear()
        return true
    }
}
