package exh.yakuyomi

import kotlinx.serialization.Serializable

/**
 * One model file as the download manifest describes it.
 *
 * Split out of the manager so the manifest *policy* — which files the bundled engine can load —
 * is a plain data contract that can be asserted without an Android context.
 */
@Serializable
data class RemoteModel(
    val role: String = "",
    val name: String,
    val url: String,
    val size: Long,
    val sha256: String,
    /**
     * Alternative models that improve quality when present but must never gate the pipeline.
     * [ModelManager.isReady] only requires the non-optional ones, and a failure here is logged
     * rather than surfaced, so a dead URL costs the user the alternative and nothing else.
     */
    val optional: Boolean = false,
)

/** The versioned manifest the app downloads to learn which model files it needs. */
@Serializable
data class ModelManifest(
    val version: String = "",
    val models: List<RemoteModel> = emptyList(),
)
