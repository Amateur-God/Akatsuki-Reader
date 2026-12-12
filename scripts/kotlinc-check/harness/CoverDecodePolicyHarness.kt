import eu.kanade.tachiyomi.data.coil.CoverDecodePolicy
import tachiyomi.core.common.util.system.ImageUtil

/**
 * Pure-JVM assertions over the policy that decides which decoder measures a cover.
 *
 * The failure this pins: covers were measured with the platform's `BitmapFactory`, which has no
 * JXL or JP2 decoder at any API level - and no AVIF decoder below Android 12 or HEIF decoder
 * below Android 9. A cover in one of those formats rendered fine (the app decodes it with
 * libvips) but arrived with no aspect ratio and no colours, so the library grid cropped it to
 * the template's ratio and the cover-seeded theme never took the cover's colour.
 *
 * The policy is the seam: the format and the API level decide the decoder, and everything else
 * about the measurement stays where it was.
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

    // ---- JXL and JP2: no platform decoder at any level ----
    listOf(ImageUtil.ImageType.JXL, ImageUtil.ImageType.JP2).forEach { type ->
        listOf(26, 28, 31, 36).forEach { sdk ->
            check(
                "$type is measured with the app decoder on API $sdk",
                !CoverDecodePolicy.platformCanDecode(type, sdk),
            )
        }
    }

    // ---- AVIF: the platform decoder arrives with Android 12 ----
    check("AVIF below Android 12 is measured with the app decoder", !CoverDecodePolicy.platformCanDecode(ImageUtil.ImageType.AVIF, 30))
    check("AVIF on Android 12 is measured with the platform decoder", CoverDecodePolicy.platformCanDecode(ImageUtil.ImageType.AVIF, 31))
    check("AVIF on a current device is measured with the platform decoder", CoverDecodePolicy.platformCanDecode(ImageUtil.ImageType.AVIF, 36))

    // ---- HEIF: the platform decoder arrives with Android 9 ----
    check("HEIF below Android 9 is measured with the app decoder", !CoverDecodePolicy.platformCanDecode(ImageUtil.ImageType.HEIF, 27))
    check("HEIF on Android 9 is measured with the platform decoder", CoverDecodePolicy.platformCanDecode(ImageUtil.ImageType.HEIF, 28))

    // ---- the formats the platform has always read ----
    listOf(
        ImageUtil.ImageType.PNG,
        ImageUtil.ImageType.JPEG,
        ImageUtil.ImageType.GIF,
        ImageUtil.ImageType.WEBP,
    ).forEach { type ->
        listOf(26, 36).forEach { sdk ->
            check(
                "$type stays with the platform decoder on API $sdk",
                CoverDecodePolicy.platformCanDecode(type, sdk),
            )
        }
    }

    // ---- an unreadable header keeps the old behaviour ----
    check("an unreadable header tries the platform decoder", CoverDecodePolicy.platformCanDecode(null, 26))
    check("an unreadable header tries the platform decoder on a current device", CoverDecodePolicy.platformCanDecode(null, 36))

    println("ok: $passed cover decode policy cases")
}
