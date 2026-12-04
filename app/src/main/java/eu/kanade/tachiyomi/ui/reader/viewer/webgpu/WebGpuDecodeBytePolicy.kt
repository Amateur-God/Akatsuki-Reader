// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** A source body crossed the live per-page ceiling before native decode or enhancement could run. */
internal class PageByteLimitException(message: String) : IOException(message)

/** Read at most [limit] bytes, failing during the read rather than allocating the whole body first. */
internal fun InputStream.readPageBytesAtMost(limit: Long): ByteArray {
    require(limit >= 0) { "Page byte limit must be non-negative" }
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(32 * 1024)
    var total = 0L
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        if (count == 0) continue
        total += count
        if (total > limit) {
            throw PageByteLimitException(
                "Page too large: more than $limit bytes (read stopped at $total)",
            )
        }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

/** JXL has a separate, lower ceiling because its native decode working set is substantially larger. */
internal fun jxlByteLimitError(byteCount: Int, format: ImageFormat?, limit: Long): String? =
    if (format == ImageFormat.JXL && byteCount.toLong() > limit) {
        "JXL too large for this device right now: $byteCount bytes > $limit"
    } else {
        null
    }
// KMK <--
