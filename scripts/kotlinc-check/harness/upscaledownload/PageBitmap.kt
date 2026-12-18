package upscale.native

import android.graphics.Bitmap

/**
 * Offline boundary for the controller's policy input and the download batch's bitmap work.
 * Fixed bounds and no bitmap, so the cache/batch decisions run without a decoder.
 * Never compiled into the app.
 */
object PageBitmap {
    fun decodeBounds(bytes: ByteArray): Pair<Int, Int> = 1000 to 1500

    fun decodeBitmap(bytes: ByteArray, maxInputPixels: Long = 16L * 1024 * 1024): Bitmap? = null

    fun compressForCache(bitmap: Bitmap): ByteArray? = null
}
