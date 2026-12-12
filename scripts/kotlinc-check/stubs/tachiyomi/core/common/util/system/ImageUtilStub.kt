package tachiyomi.core.common.util.system

/**
 * Offline stub for check.sh: the two animated-detection overloads the upscaling spine calls.
 * Never compiled into the app.
 */
object ImageUtil {
    fun isAnimatedAndSupported(bytes: ByteArray): Boolean = false

    /** The real method reads the header; offline it cannot, so it answers "no format". */
    fun findImageType(stream: java.io.InputStream): ImageType? = null

    /**
     * The real enum's shape, mirrored so a file that switches on it compiles offline.
     *
     * The names are what the cover decode policy switches on, so they have to match the real
     * `ImageUtil.ImageType` exactly - a renamed entry would make the policy answer for a format
     * the app no longer has. The Gradle test compiles the real enum, so the two are checked
     * against each other there.
     */
    enum class ImageType {
        AVIF,
        GIF,
        HEIF,
        JPEG,
        JXL,
        PNG,
        WEBP,
        JP2,
    }
}
