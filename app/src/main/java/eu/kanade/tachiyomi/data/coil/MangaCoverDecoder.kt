package eu.kanade.tachiyomi.data.coil

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import ca.mpreg.imagedecoder.ImageDecoder
import okio.BufferedSource
import tachiyomi.core.common.util.system.ImageUtil
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

/**
 * Measures a cover the way the app draws it.
 *
 * The app renders covers with the new (libvips) decoder, which reads every format the sources
 * ship - AVIF, JXL, HEIF, JP2 among them. The measurement path used to go through the platform's
 * `BitmapFactory`, which has no JXL or JP2 decoder at any API level: handed one it opens the
 * file, recognises nothing and returns null. The cover still rendered, but it lost the aspect
 * ratio the library grid sizes it by - so it was cropped to the template's ratio - and the
 * colours the details screen tints itself with.
 *
 * So the cover is measured with a decoder that can read it: `BitmapFactory` for the formats the
 * platform handles, the app's own decoder for the rest.
 */
internal object MangaCoverDecoder {

    /**
     * A measured cover: the bitmap to sample colours from, and the cover's true pixel size.
     */
    class Decoded(val bitmap: Bitmap, val width: Int, val height: Int)

    /**
     * Decodes [file] or [bufferedSource] far enough to measure the cover.
     *
     * [sample] is the factor each edge is reduced by (4 means a quarter of the width and the
     * height). Returns null when the cover cannot be read at all - a missing file, a truncated
     * download, a format no decoder claims.
     */
    fun decode(file: File?, bufferedSource: BufferedSource?, sample: Int): Decoded? {
        val source = source(file, bufferedSource) ?: return null
        val type = typeOf(source)
        return if (CoverDecodePolicy.platformCanDecode(type, Build.VERSION.SDK_INT)) {
            decodeWithPlatform(source, sample)
        } else {
            decodeWithNativeDecoder(source, sample)
        }
    }

    /**
     * Where the cover's bytes come from.
     *
     * A file is streamed from disk, twice: once to recognise the format and once to decode it.
     * A source is copied once instead, because the source Coil is about to decode the very same
     * cover from is read by both sides at once - and a copy is what the measurement needs to see
     * a whole cover rather than whatever is left after the other side's read.
     */
    private sealed interface CoverSource {
        /** Opens the bytes for reading, from the beginning. */
        fun open(): InputStream

        class FromFile(private val file: File) : CoverSource {
            override fun open(): InputStream = file.inputStream()
        }

        class FromBufferedSource(source: BufferedSource) : CoverSource {
            private val bytes: ByteArray by lazy { source.peek().readByteArray() }

            override fun open(): InputStream = ByteArrayInputStream(bytes)
        }
    }

    private fun source(file: File?, bufferedSource: BufferedSource?): CoverSource? = when {
        bufferedSource != null -> CoverSource.FromBufferedSource(bufferedSource)
        file?.exists() == true -> CoverSource.FromFile(file)
        else -> null
    }

    /**
     * The cover's format, read from its header.
     *
     * Null when the header cannot be read or names no format the app knows - the platform
     * decoder gets the cover then, as it always did.
     */
    private fun typeOf(source: CoverSource): ImageUtil.ImageType? =
        try {
            source.open().use { ImageUtil.findImageType(it) }
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }

    /**
     * The platform decode: the formats it knows, sampled down to what the palette needs.
     */
    private fun decodeWithPlatform(source: CoverSource, sample: Int): Decoded? {
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = try {
            source.open().use { BitmapFactory.decodeStream(it, null, options) }
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        } ?: return null
        // The sampled size describes the cover exactly as well as the full one does: both
        // edges carry the same factor, so the ratio is the ratio.
        return Decoded(bitmap, options.outWidth, options.outHeight)
    }

    /**
     * The app's own decode: the formats the platform has no decoder for.
     *
     * The decoder is opened over the whole cover and closed afterwards; the bitmap it hands
     * back is software, so the palette can read its pixels.
     */
    private fun decodeWithNativeDecoder(source: CoverSource, sample: Int): Decoded? {
        val decoder = try {
            source.open().use { ImageDecoder.open(it) }
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        } ?: return null
        return try {
            val width = decoder.width
            val height = decoder.height
            Decoded(decoder.decodeToBitmap(null, sample), width, height)
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        } finally {
            runCatching { decoder.close() }
        }
    }
}
