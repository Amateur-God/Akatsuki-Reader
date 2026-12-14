package upscale.model

/** SIMPLE-mode model boundary; no native candidate is consulted. Never compiled into the app. */
enum class UpscaleModelFormat {
    NCNN,
    ONNX,
}

data class UpscaleArtifact(
    val name: String,
    val sha256: String,
)

data class ResolvedUpscaleModel(
    val artifacts: List<UpscaleArtifact>,
)

class UpscaleModelManager {
    fun isModelReady(modelId: String, format: UpscaleModelFormat? = null): Boolean = false

    fun resolvedModelById(modelId: String, format: UpscaleModelFormat): ResolvedUpscaleModel? = null

    fun candidateModels(
        family: String,
        format: UpscaleModelFormat,
        wantedScale: Float,
    ): List<Pair<String, Int>> = emptyList()
}
