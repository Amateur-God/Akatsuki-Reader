package eu.kanade.tachiyomi.ui.reader.model

import android.graphics.BitmapFactory
import ca.mpreg.imagedecoder.ImageDecoder
import kotlinx.coroutines.CancellationException
import java.io.FilterInputStream
import java.io.InputStream

/**
 * Reads a page's pixel size from its header, without decoding the pixels.
 *
 * The reader needs a page's proportions to tell a long strip from an ordinary page (issue #168),
 * and it needs them for every format the app can display - JXL, JP2, AVIF and HEIF included. The
 * app's own decoder is the one that answers for most of them, opened in its streaming mode, which
 * reads the header and stops there; the platform's bounds query covers the formats that decoder
 * refuses to stream.
 *
 * The stream is wrapped twice over, and both wrappers are about the same thing: the reader wants
 * a number, not the picture. The decoder is told the stream is incomplete, so it stops as soon as
 * the header has been parsed, and the wrapper reports nothing available and hands out a bounded
 * amount of data, so a page-sized file is never buffered just to learn how tall it is - and a body
 * that is not an image at all is not read to its end before the decoder gives up on it.
 */
internal object PageSizeReader {

    /** How much of the page is offered to the decoder while it looks for the header. */
    private const val HEADER_LIMIT = 1024 * 1024

    /**
     * The page's pixel size, or null when it cannot be read.
     *
     * Never throws: a page the reader cannot measure is a page the reader cannot classify, and
     * that is no reason to take the reader down.
     */
    fun read(openStream: () -> InputStream?): Pair<Int, Int>? =
        nativeSize(openStream) ?: platformSize(openStream)

    /**
     * The app's own decoder, in the mode that reads the header and stops.
     *
     * This is the decoder every format the app displays goes through, and it reads JXL and AVIF -
     * two formats the platform cannot read at all.
     */
    private fun nativeSize(openStream: () -> InputStream?): Pair<Int, Int>? = try {
        val stream = openStream() ?: return null
        stream.use { source ->
            ImageDecoder.open(HeaderOnlyStream(source, HEADER_LIMIT), complete = false).use { decoder ->
                decoder.width to decoder.height
            }
        }
    } catch (e: Throwable) {
        if (e is CancellationException) throw e
        null
    }

    /**
     * The platform's bounds query, for the formats the native decoder will not stream.
     *
     * GIF, HEIF, JP2 and TIFF need the whole file before the native decoder looks at them, and
     * TIFF the platform cannot read at all. `BitmapFactory` answers the same question for the
     * first three, from the header alone.
     */
    private fun platformSize(openStream: () -> InputStream?): Pair<Int, Int>? = try {
        val stream = openStream() ?: return null
        stream.use { source ->
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(source, null, options)
            if (options.outWidth > 0 && options.outHeight > 0) {
                options.outWidth to options.outHeight
            } else {
                null
            }
        }
    } catch (e: Throwable) {
        if (e is CancellationException) throw e
        null
    }

    /**
     * A stream that reads at most [limit] bytes and reports nothing available.
     *
     * The native decoder reads in 64 KiB chunks and stops once the header has been parsed *and*
     * the stream has nothing more to offer, so reporting zero available bytes is what makes it
     * stop. The limit is the other half of the same bargain: without it, a body that is not an
     * image would be read to its end before the decoder could reject it.
     */
    private class HeaderOnlyStream(
        stream: InputStream,
        private val limit: Int,
    ) : FilterInputStream(stream) {

        private var consumed = 0

        override fun available(): Int = 0

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (consumed >= limit) return -1
            val allowed = minOf(len, limit - consumed)
            val count = super.read(b, off, allowed)
            if (count > 0) consumed += count
            return count
        }
    }
}
