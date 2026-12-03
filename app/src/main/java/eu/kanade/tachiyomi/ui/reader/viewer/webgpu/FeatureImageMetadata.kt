// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import de.stefan_oltmann.kim.Kim
import de.stefan_oltmann.kim.android.readMetadata
import de.stefan_oltmann.kim.format.tiff.constant.TiffTag

internal data class FeatureImageMetadata(
    val exifOrientation: Int = 1,
    val spreadPosition: WebGpuViewer.SpreadPosition? = null,
)

private val orientationDigits = Regex("\\d+")

/** One metadata parse feeds orientation and split-side tags; transforms cannot strip either. */
internal fun readFeatureImageMetadata(bytes: ByteArray, dualMode: Boolean): FeatureImageMetadata {
    return try {
        val metadata = Kim.readMetadata(bytes.inputStream(), bytes.size.toLong()) ?: return FeatureImageMetadata()
        val orientation = metadata.findStringValue(TiffTag.TIFF_TAG_ORIENTATION)
            ?.let { raw -> orientationDigits.find(raw)?.value?.toIntOrNull() }
            ?.takeIf { it in 1..8 } ?: 1
        val side = if (dualMode) {
            when (metadata.findStringValue(TiffTag.TIFF_TAG_PAGE_NAME)) {
                "Left" -> WebGpuViewer.SpreadPosition.LEFT
                "Right" -> WebGpuViewer.SpreadPosition.RIGHT
                null -> null
                else -> WebGpuViewer.SpreadPosition.SINGLE
            }
        } else {
            null
        }
        FeatureImageMetadata(orientation, side)
    } catch (_: Throwable) {
        FeatureImageMetadata()
    }
}
// KMK <--
