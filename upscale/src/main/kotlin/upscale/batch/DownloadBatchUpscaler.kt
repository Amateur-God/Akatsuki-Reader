package upscale.batch

import android.graphics.Bitmap
import android.graphics.Canvas
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import upscale.native.PageBitmap
import upscale.native.SimpleResampler

/** One original page offered to a download batch, with its reader page index. */
data class UpscalePage(val pageIndex: Int, val bytes: ByteArray)

/**
 * Bitmap mechanics for download-time batching: stitch consecutive same-width pages into one
 * inference input, then cut the native output back into pages at exact offsets.
 *
 * Each output page is produced the way the single-page path produces one: crop at native scale,
 * apply the no-op guard against the page's own size, rescale to the plan's target and encode with
 * [PageBitmap.compressForCache]. Splitting before that rescale is what keeps a batched page's
 * geometry identical to a singly upscaled one.
 */
internal object DownloadBatchUpscaler {

    /** Per-page results keyed by page index. A missing key means the caller keeps the original. */
    data class Outcome(val outputs: Map<Int, ByteArray>, val ran: Boolean)

    /**
     * Runs one stitched inference over [pages] and splits the result.
     *
     * [infer] receives the stitched bitmap and returns the native-scale output (or null on
     * failure); it never takes ownership of its input. [Outcome.ran] says whether a stitched
     * inference was attempted, so the caller can tell "not batchable" from "batch failed".
     */
    suspend fun upscale(
        pages: List<UpscalePage>,
        nativeScale: Int,
        scale: Float,
        infer: suspend (Bitmap) -> Bitmap?,
    ): Outcome {
        val decoded = pages.mapNotNull { page ->
            PageBitmap.decodeBitmap(page.bytes)?.let { page.pageIndex to it }
        }
        if (decoded.size < 2) {
            decoded.forEach { (_, bitmap) -> bitmap.recycle() }
            return Outcome(emptyMap(), ran = false)
        }
        val sizes = decoded.map { (index, bitmap) -> PageGeometry(index, bitmap.width, bitmap.height) }
        val stitched = stitch(decoded.map { it.second })
        decoded.forEach { (_, bitmap) -> bitmap.recycle() }
        if (stitched == null) return Outcome(emptyMap(), ran = false)

        val native = try {
            infer(stitched)
        } finally {
            stitched.recycle()
        } ?: return Outcome(emptyMap(), ran = true)

        return try {
            Outcome(split(native, sizes, nativeScale, scale), ran = true)
        } finally {
            native.recycle()
        }
    }

    private fun stitch(bitmaps: List<Bitmap>): Bitmap? {
        if (bitmaps.isEmpty()) return null
        val width = bitmaps.first().width
        if (width <= 0 || bitmaps.any { it.width != width || it.height <= 0 }) return null
        val height = bitmaps.sumOf { it.height }
        return try {
            val combined = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(combined)
            var top = 0
            for (bitmap in bitmaps) {
                // SRC_OVER onto a fully transparent canvas copies the source pixels (alpha
                // included) unchanged, so a page with transparency keeps it.
                canvas.drawBitmap(bitmap, 0f, top.toFloat(), null)
                top += bitmap.height
            }
            combined
        } catch (e: OutOfMemoryError) {
            System.gc()
            logcat(LogPriority.WARN, e) { "Upscale batch stitch OOM ${width}x$height" }
            null
        } catch (e: IllegalArgumentException) {
            logcat(LogPriority.WARN, e) { "Upscale batch stitch failed ${width}x$height" }
            null
        }
    }

    private fun split(
        native: Bitmap,
        pages: List<PageGeometry>,
        nativeScale: Int,
        scale: Float,
    ): Map<Int, ByteArray> {
        val outputs = mutableMapOf<Int, ByteArray>()
        for (slice in BatchGeometry.slices(pages, nativeScale)) {
            val page = pages.firstOrNull { it.index == slice.index } ?: continue
            val (targetWidth, targetHeight) = SimpleResampler.scaledDimensions(page.width, page.height, scale)
            // The single-page path skips a request that clamps back onto the source size.
            if (targetWidth == page.width && targetHeight == page.height) continue
            if (slice.top + slice.height > native.height || slice.width > native.width) continue
            val crop = try {
                Bitmap.createBitmap(native, 0, slice.top, slice.width, slice.height)
            } catch (e: OutOfMemoryError) {
                System.gc()
                logcat(LogPriority.WARN, e) { "Upscale batch crop OOM page=${slice.index}" }
                continue
            } catch (e: IllegalArgumentException) {
                logcat(LogPriority.WARN, e) { "Upscale batch crop failed page=${slice.index}" }
                continue
            }
            var scaled: Bitmap? = null
            try {
                scaled = if (crop.width == targetWidth && crop.height == targetHeight) {
                    crop
                } else {
                    Bitmap.createScaledBitmap(crop, targetWidth, targetHeight, true)
                }
                PageBitmap.compressForCache(scaled)?.let { outputs[slice.index] = it }
            } catch (e: OutOfMemoryError) {
                System.gc()
                logcat(LogPriority.WARN, e) { "Upscale batch encode OOM page=${slice.index}" }
            } catch (e: IllegalArgumentException) {
                logcat(LogPriority.WARN, e) { "Upscale batch encode failed page=${slice.index}" }
            } finally {
                if (scaled !== null && scaled !== crop) scaled.recycle()
                crop.recycle()
            }
        }
        return outputs
    }
}
