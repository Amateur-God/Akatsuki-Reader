package mihon.data.extension.service

import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.Source
import okio.buffer
import java.io.IOException

/**
 * Largest compressed response body the app will read for an extension-store document.
 *
 * Both the store index and its per-store extension list are remote documents a repository
 * controls. Real indexes are a few hundred kilobytes; 16 MiB leaves ample room for large
 * catalogs while bounding what a hostile repository can make the app download.
 */
internal const val MAX_COMPRESSED_BYTES = 16L * 1024 * 1024

/**
 * Largest uncompressed document the app will hand to a decoder.
 *
 * A gzipped body can be tiny but expand to a huge JSON or protobuf stream. Real indexes are a
 * few hundred kilobytes; 16 MiB leaves ample room and keeps streaming decoders from reading
 * an unbounded body. This is separate from [MAX_COMPRESSED_BYTES]: the compressed wire body
 * and the decoded stream have different sizes.
 */
internal const val MAX_DECOMPRESSED_BYTES = 16L * 1024 * 1024

/**
 * Backwards-compatible name for the uncompressed extension-index cap.
 *
 * New code should use [MAX_DECOMPRESSED_BYTES] for uncompressed bodies and
 * [MAX_COMPRESSED_BYTES] for compressed wire bodies.
 */
internal const val MAX_EXTENSION_INDEX_BYTES = MAX_DECOMPRESSED_BYTES

/**
 * Reads [this] source to its end, refusing anything larger than [maxBytes].
 *
 * [BufferedSource.request] stops as soon as `maxBytes + 1` are buffered, so an oversized body is
 * never read further than the cap. A body that ends earlier is ordinary EOF and is returned in
 * full.
 */
internal fun BufferedSource.readBoundedByteArray(maxBytes: Long = MAX_EXTENSION_INDEX_BYTES): ByteArray {
    require(maxBytes > 0L) { "maxBytes must be positive" }
    request(maxBytes + 1)
    if (buffer.size > maxBytes) {
        throw IOException("Extension index too large: exceeds the $maxBytes byte limit")
    }
    return readByteArray()
}

/**
 * Wraps [this] source so it refuses to yield more than [maxBytes] bytes.
 *
 * Unlike [readBoundedByteArray], this does not materialize the body first: a streaming decoder
 * (`Json.decodeFromBufferedSource`, protobuf, etc.) still reads incrementally, but the underlying
 * source is not read past `maxBytes + 1`. Oversized bodies fail with an `IOException` naming the
 * limit instead of being silently accepted or read to end-of-stream.
 */
internal fun Source.withByteLimit(maxBytes: Long = MAX_DECOMPRESSED_BYTES): BufferedSource {
    require(maxBytes > 0L) { "maxBytes must be positive" }
    return object : ForwardingSource(this) {
        private var totalBytesRead = 0L

        override fun read(sink: Buffer, byteCount: Long): Long {
            val read = super.read(sink, byteCount)
            if (read > 0L) {
                totalBytesRead += read
                if (totalBytesRead > maxBytes) {
                    throw IOException("Extension index too large: exceeds the $maxBytes byte limit")
                }
            }
            return read
        }
    }.buffer()
}
