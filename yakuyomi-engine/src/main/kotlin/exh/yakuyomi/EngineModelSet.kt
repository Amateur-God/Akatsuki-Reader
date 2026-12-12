package exh.yakuyomi

/**
 * The model set the bundled engine can actually load.
 *
 * The remote manifest tracks the upstream engine, which can be ahead of the engine this app
 * ships: models-v5 replaced the ORT OCR with an NCNN one, and the bundled engine only resolves
 * a `.onnx` OCR. Installing that set wholesale leaves the OCR stage with no model it can load —
 * the reader then shows a translation that never appears, with no error to act on. The manifest
 * also lists the night-reading character segmenters, which this app has no renderer for and
 * which would otherwise be reported as missing models forever.
 *
 * Each required role therefore comes from the remote manifest only when the engine can load it;
 * [PINNED] fills the roles it cannot. Pure policy, no Android: the same rule is asserted
 * off-device by the offline harness and by the module's unit test.
 */
internal object EngineModelSet {

    /** The roles the translation pipeline needs; everything else is optional. */
    val REQUIRED_ROLES = listOf("detector", "ocr", "inpainter")

    /**
     * The pinned set — the fallback when the manifest can't be fetched, and the fill for the
     * roles the bundled engine cannot load from a newer manifest.
     *
     * Pinned to the model set the bundled engine resolves: DBNet detection (models-v3), the ORT
     * int8 OCR (models-v2) and AOT-GAN inpainting (models-v2).
     */
    val PINNED: List<RemoteModel> = listOf(
        RemoteModel(
            role = "detector",
            name = "dbnet_detect.ncnn.param",
            url = "https://github.com/joyeli/yakuyomi-engine/releases/download/models-v3/dbnet_detect.ncnn.param",
            size = 13392,
            sha256 = "9e6db2f8c6b0662ab00eb2100b3373d3c984a235eaac0e61c0b2a484ee1ff7b5",
        ),
        RemoteModel(
            role = "detector",
            name = "dbnet_detect.ncnn.bin",
            url = "https://github.com/joyeli/yakuyomi-engine/releases/download/models-v3/dbnet_detect.ncnn.bin",
            size = 153010556,
            sha256 = "f57bdbede7764a534c56e88be0269602259a7fcd47e54e8b7d954fd0fcc55c3d",
        ),
        RemoteModel(
            role = "ocr",
            name = "ocr_int8.onnx",
            url = "https://github.com/joyeli/yakuyomi-engine/releases/download/models-v2/ocr_int8.onnx",
            size = 43625294,
            sha256 = "353e68a5506a6b8967905cd9b3c59e67708df1bc6812e105aa54d4e829fa4c5c",
        ),
        RemoteModel(
            role = "inpainter",
            name = "mit_aot_fixed512.ncnn.param",
            url = "https://github.com/joyeli/yakuyomi-engine/releases/download/models-v2/mit_aot_fixed512.ncnn.param",
            size = 33810,
            sha256 = "f21ef860d21a6cdf60dfb1742c08d1c0d98837bceeb2ee3fe9c2dbbeee7d32b5",
        ),
        RemoteModel(
            role = "inpainter",
            name = "mit_aot_fixed512.ncnn.bin",
            url = "https://github.com/joyeli/yakuyomi-engine/releases/download/models-v2/mit_aot_fixed512.ncnn.bin",
            size = 11366088,
            sha256 = "a52db45eafc1dd2aa4ce9a339c711917fa98fefb31ce4506d4c95e8b5e3560b6",
        ),
    )

    /**
     * Whether the bundled engine can load [model] — the mirror of its model-set resolution: an
     * ORT OCR (`.onnx`), a detector (`.param` with `dbnet`) or an inpainter (`.param` with
     * `aot`), plus the `.bin` companions of the latter two.
     */
    fun engineCanLoad(model: RemoteModel): Boolean {
        val name = model.name.lowercase()
        return when {
            name.endsWith(".onnx") -> name.contains("ocr")
            name.endsWith(".param") -> name.contains("dbnet") || name.contains("aot")
            name.endsWith(".bin") -> {
                val base = name.removeSuffix(".bin")
                base.contains("dbnet") || base.contains("aot")
            }
            else -> false
        }
    }

    /**
     * The model set to install: every required role the engine can load from [remote], and the
     * pinned files for the roles it cannot.
     */
    fun reconcile(remote: List<RemoteModel>, pinned: List<RemoteModel> = PINNED): List<RemoteModel> {
        val compatible = remote.filter(::engineCanLoad)
        val remoteByRole = compatible.groupBy { it.role }
        val pinnedByRole = pinned.groupBy { it.role }

        return REQUIRED_ROLES.flatMap { role ->
            val remoteRole = remoteByRole[role].orEmpty()
            val pinnedRole = pinnedByRole[role].orEmpty()
            when {
                remoteRole.isEmpty() -> pinnedRole
                // A detector or inpainter is a `.param` plus its `.bin` companion; a remote role
                // that ships only the `.param` cannot replace the pinned pair.
                role != "ocr" && remoteRole.none { it.name.endsWith(".bin") } -> pinnedRole
                else -> remoteRole
            }
        }
    }
}
