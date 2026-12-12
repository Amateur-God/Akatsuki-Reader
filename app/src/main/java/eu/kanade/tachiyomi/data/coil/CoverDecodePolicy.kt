package eu.kanade.tachiyomi.data.coil

import tachiyomi.core.common.util.system.ImageUtil

/**
 * Which decoder can read a cover of a given format.
 *
 * Split out from the decode itself so the choice can be exercised without a device: the format
 * decides the decoder, the API level decides whether the platform has one.
 *
 * Deliberately free of Android imports - this is the policy the cover measurement runs on, and
 * the offline harness compiles this file exactly as it is.
 */
internal object CoverDecodePolicy {

    /** Android 9 (API 28) is where the platform gained a HEIF decoder. */
    const val HEIF_PLATFORM_API = 28

    /** Android 12 (API 31) is where the platform gained an AVIF decoder. */
    const val AVIF_PLATFORM_API = 31

    /**
     * Whether the platform's `BitmapFactory` can decode [type] on [sdkInt].
     *
     * PNG, JPEG, GIF and WebP have been decodable since the first Android. HEIF arrived with
     * Android 9 and AVIF with Android 12, so below those levels the platform reads neither and
     * the app's own decoder has to. JXL and JP2 have no platform decoder at any level - the app
     * reads those through libvips - so a cover in either format is measured with the same
     * decoder that renders it.
     *
     * An unrecognised header ([type] is null) answers true: the platform decoder is the one
     * that has always been tried for it, and a format nothing can name is a format the app's
     * decoder will not read either.
     */
    fun platformCanDecode(type: ImageUtil.ImageType?, sdkInt: Int): Boolean = when (type) {
        null -> true
        ImageUtil.ImageType.HEIF -> sdkInt >= HEIF_PLATFORM_API
        ImageUtil.ImageType.AVIF -> sdkInt >= AVIF_PLATFORM_API
        ImageUtil.ImageType.JXL, ImageUtil.ImageType.JP2 -> false
        else -> true
    }
}
