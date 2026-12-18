package upscale.batch

/**
 * One image entry the download upscaler may batch: its reader page index, measured size and
 * encoded byte count (0 when the container cannot report it cheaply).
 *
 * Pure data with no Android types so the planner runs in the offline harness against the same
 * source the app ships.
 */
data class PageGeometry(
    val index: Int,
    val width: Int,
    val height: Int,
    val byteCount: Long = 0L,
)

/**
 * Bounds a stitched batch must respect, in SOURCE pixels.
 *
 * They come from the native backend's own limits, not from a preference: [forNativeScale] mirrors
 * `upscale_jni.cpp`'s `kMaxDimension` (8192) and `kMaxPixels` (16 MP), which are checked against
 * the NATIVE output (source x nativeScale), plus the policy's source-byte cap.
 */
data class BatchCaps(
    val maxWidth: Int,
    val maxHeight: Int,
    val maxPixels: Long,
    val maxBytes: Long,
) {
    companion object {
        const val MAX_NATIVE_DIMENSION = 8192
        const val MAX_NATIVE_PIXELS = 16L * 1024 * 1024

        fun forNativeScale(nativeScale: Int, maxBytes: Long): BatchCaps {
            val scale = nativeScale.coerceAtLeast(1)
            return BatchCaps(
                maxWidth = (MAX_NATIVE_DIMENSION / scale).coerceAtLeast(1),
                maxHeight = (MAX_NATIVE_DIMENSION / scale).coerceAtLeast(1),
                maxPixels = (MAX_NATIVE_PIXELS / (scale.toLong() * scale)).coerceAtLeast(1L),
                maxBytes = maxBytes.coerceAtLeast(0L),
            )
        }
    }
}

/** A consecutive run of same-width pages that one inference can serve together. */
data class PageBatch(val pages: List<PageGeometry>) {
    val width: Int get() = pages.firstOrNull()?.width ?: 0
    val totalHeight: Int get() = pages.sumOf { it.height }
    val totalPixels: Long get() = width.toLong() * totalHeight
    val totalBytes: Long get() = pages.sumOf { it.byteCount }
    val size: Int get() = pages.size
}

/**
 * Packs a chapter's measured pages into stitched batches.
 *
 * Rules: same-width neighbours only; every batch within [BatchCaps]; a page that cannot fit even
 * alone becomes its own batch (the single-page path then runs it exactly as before); and the tail
 * is rebalanced so the last batch is not a stub.
 */
object BatchPlanner {

    fun plan(pages: List<PageGeometry>, caps: BatchCaps): List<PageBatch> {
        if (pages.isEmpty()) return emptyList()
        val batches = mutableListOf<PageBatch>()
        var current = mutableListOf<PageGeometry>()
        for (page in pages) {
            if (current.isNotEmpty() && !fits(current, page, caps)) {
                batches += PageBatch(current)
                current = mutableListOf()
            }
            current += page
        }
        if (current.isNotEmpty()) batches += PageBatch(current)
        rebalanceTail(batches, caps)
        return batches
    }

    private fun fits(current: List<PageGeometry>, next: PageGeometry, caps: BatchCaps): Boolean {
        val width = current.first().width
        if (next.width != width) return false
        val height = current.sumOf { it.height } + next.height
        val bytes = current.sumOf { it.byteCount } + next.byteCount
        return width <= caps.maxWidth &&
            height <= caps.maxHeight &&
            width.toLong() * height <= caps.maxPixels &&
            bytes <= caps.maxBytes
    }

    /** Singletons are exempt: an oversized page still runs, through the single-page path. */
    private fun withinCaps(batch: PageBatch, caps: BatchCaps): Boolean =
        batch.size <= 1 ||
            (
                batch.width <= caps.maxWidth &&
                    batch.totalHeight <= caps.maxHeight &&
                    batch.totalPixels <= caps.maxPixels &&
                    batch.totalBytes <= caps.maxBytes
                )

    /**
     * The last batch should not be a stub. Re-splits the final pair evenly by pixel weight when
     * the tail is under half of its predecessor and both halves still obey the caps; otherwise
     * leaves the greedy packing alone.
     */
    private fun rebalanceTail(batches: MutableList<PageBatch>, caps: BatchCaps) {
        if (batches.size < 2) return
        val previous = batches[batches.size - 2]
        val tail = batches[batches.size - 1]
        if (previous.size <= 1 || tail.totalPixels * 2 >= previous.totalPixels) return
        if (previous.width != tail.width) return
        if (!withinCaps(previous, caps) || !withinCaps(tail, caps)) return
        val combined = previous.pages + tail.pages
        val half = combined.sumOf { it.height.toLong() } / 2
        var accumulated = 0L
        var split = 1
        for (i in combined.indices) {
            accumulated += combined[i].height
            if (accumulated >= half) {
                split = i + 1
                break
            }
        }
        split = split.coerceIn(1, combined.size - 1)
        val head = PageBatch(combined.subList(0, split))
        val rest = PageBatch(combined.subList(split, combined.size))
        if (!withinCaps(head, caps) || !withinCaps(rest, caps)) return
        batches[batches.size - 2] = head
        batches[batches.size - 1] = rest
    }
}
