package upscale.model

import kotlinx.serialization.Serializable

/** A single backend-specific model file in the upscaler manifest. */
@Serializable
data class UpscaleArtifact(
    val format: String,
    val role: String,
    val name: String,
    val url: String,
    val size: Long,
    val sha256: String,
    val inputOrder: Int? = null,
    val outputOrder: Int? = null,
)

/**
 * Border crop, in input pixels per side, of networks that are fully convolutional and strip a
 * fixed border (they have no border-handling nodes, so the first/last rows and columns of the
 * input fall outside the reliably-reconstructable region). Measured by running the shipped
 * weights and comparing input and output sizes:
 *
 *   realcugan-2x  (up2x-denoise2x.param/.onnx)  out = 2*in - 72  -> 18 px per side
 *   realcugan-3x  (up3x-denoise3x.param)        out = 3*in - 84  -> 14 px per side
 *   waifu2x-2x    (noise2 upresnet10)           out = 2*in - 72  -> 18 px per side
 *   realesrgan anime x2/x4                      out = scale*in   ->  0 px
 *
 * A tiling renderer must pad a tile's core by at least this many pixels on every side, or the
 * model answers with fewer than `scale * core` pixels and the tile cannot be composited — which
 * surfaces to the user as "inference returned nothing" for every single page. [padding] below is
 * therefore validated against this floor at manifest load; see UpscaleModelManager.
 */
object UpscaleBorderCrop {
    fun requiredPadding(family: String, nativeScale: Int): Int = when (family.trim().uppercase()) {
        "REAL_CUGAN" -> when (nativeScale) {
            2 -> 18
            3 -> 14
            else -> 0
        }
        "WAIFU2X" -> when (nativeScale) {
            2 -> 18
            else -> 0
        }
        else -> 0
    }
}

/** A logical upscaler model and the metadata needed to run it safely. */
@Serializable
data class UpscaleModelSpec(
    val id: String,
    val family: String,
    val label: String,
    val nativeScale: Int,
    val tileSize: Int = 128,
    val padding: Int = 16,
    /**
     * Channel order the network consumes, 0 = RGB, 1 = BGR.
     *
     * [inputOrder] and [outputOrder] must describe the SAME convention: none of the shipped
     * networks permutes channels internally, so a mismatch swaps red and blue (blue-skinned
     * characters) rather than correcting anything. The old output default of 1 against an RGB
     * input was exactly that bug. Declare orders per artifact when a model's formats disagree;
     * otherwise leave both at RGB.
     */
    val inputOrder: Int = 0,
    val outputOrder: Int = 0,
    val artifacts: List<UpscaleArtifact> = emptyList(),
    /** Set for user-imported models; they live outside the manifest and are deletable. */
    val imported: Boolean = false,
) {
    /** Padding floor this model's network needs for the tile output to cover its core. */
    val requiredBorderPadding: Int get() = UpscaleBorderCrop.requiredPadding(family, nativeScale)

    /** True when the configured [padding] is enough for the model's border crop. */
    val hasSufficientPadding: Boolean get() = padding >= requiredBorderPadding
}

@Serializable
data class UpscaleManifest(
    val version: Int = 0,
    val models: List<UpscaleModelSpec> = emptyList(),
)

enum class UpscaleModelFormat {
    NCNN,
    ONNX,
}

data class ResolvedUpscaleModel(
    val spec: UpscaleModelSpec,
    val format: UpscaleModelFormat,
    val artifacts: List<UpscaleArtifact>,
) {
    val id: String get() = spec.id
    val family: String get() = spec.family
    val nativeScale: Int get() = spec.nativeScale
    val tileSize: Int get() = spec.tileSize
    val padding: Int get() = spec.padding

    /**
     * Channel order of the artifact actually being run. Orders are per artifact because the
     * formats of one model can disagree: its NCNN weights and its ONNX export are separate
     * conversions and may use different conventions. Resolving the first declared order
     * regardless of format fed the NCNN path the ONNX answer, swapping red and blue
     * (blue-skinned characters) on devices where NCNN serves the page. The input and output
     * order of one artifact must still agree - none of the shipped networks permutes channels.
     */
    fun inputOrder(format: UpscaleModelFormat): Int =
        artifacts.firstOrNull {
            it.inputOrder != null && it.format.equals(format.name, ignoreCase = true)
        }?.inputOrder ?: spec.inputOrder

    fun outputOrder(format: UpscaleModelFormat): Int =
        artifacts.firstOrNull {
            it.outputOrder != null && it.format.equals(format.name, ignoreCase = true)
        }?.outputOrder ?: spec.outputOrder

    fun artifact(role: String): UpscaleArtifact? = artifacts.firstOrNull { it.role == role }
}
