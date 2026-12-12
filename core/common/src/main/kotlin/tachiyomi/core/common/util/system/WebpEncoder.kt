package tachiyomi.core.common.util.system

import android.graphics.Bitmap
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.OutputStream

/**
 * WebP encoding that works on every API level the app supports.
 *
 * `Bitmap.CompressFormat.WEBP_LOSSY` only exists from API 30. Naming it directly makes the
 * runtime resolve a static field that older releases do not have, which fails with
 * `NoSuchFieldError` — an `Error`, not an `Exception`, so every `catch (e: Exception)` around
 * the call misses it and the whole job dies instead of failing one page. The constant is
 * therefore reached through a holder class that only API 30+ ever loads; older releases encode
 * with the deprecated `WEBP`, which has always meant lossy.
 */
object WebpEncoder {

    /**
     * Encodes [bitmap] as lossy WebP into [output].
     *
     * @param quality the encoder quality, 0-100.
     * @return whether the encoder accepted the bitmap.
     */
    fun compress(bitmap: Bitmap, quality: Int, output: OutputStream): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Lossy.encode(bitmap, quality, output)
        } else {
            compressLegacy(bitmap, quality, output)
        }

    /** The pre-API-30 name for the same lossy encoding. */
    @Suppress("DEPRECATION")
    private fun compressLegacy(bitmap: Bitmap, quality: Int, output: OutputStream): Boolean =
        bitmap.compress(Bitmap.CompressFormat.WEBP, quality, output)
}

/**
 * Holder for the API 30+ constant.
 *
 * A separate class keeps the field lookup out of [WebpEncoder]'s own verification path, so a
 * device that cannot resolve the constant never loads the class that mentions it.
 */
@RequiresApi(Build.VERSION_CODES.R)
private object Lossy {
    fun encode(bitmap: Bitmap, quality: Int, output: OutputStream): Boolean =
        bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, quality, output)
}
