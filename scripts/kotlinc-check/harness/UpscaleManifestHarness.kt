import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import upscale.model.UpscaleBorderCrop
import upscale.model.UpscaleModelSpec
import java.io.File

/**
 * Issue #155: every native upscale attempt failed with "inference returned nothing".
 *
 * Root cause: the shipped Real-CUGAN / waifu2x weights are fully convolutional and strip a fixed
 * border — measured out = scale*in - 2*scale*borderCrop (realcugan-2x and waifu2x: 18 input px
 * per side; realcugan-3x: 14; realesrgan anime: 0). The manifest padded tiles by only 16 px, so a
 * tile's network output was smaller than `core * scale`, the compositor rejected it
 * ([upscale_jni.cpp] copyOutputTile == false / OrtUpscaleSession's `tileOutputWidth < coreOutputWidth`)
 * and every page failed inference.
 *
 * Two adjacent defects fixed in the same manifest: the ONNX external-data files were downloaded
 * under names that do not match the path embedded in the .onnx (ORT resolves it relative to the
 * model file, so realcugan-2x / realesrgan-4x could never open), and waifu2x's ONNX export has a
 * fixed 90x90 input the tiler can never feed, so it was removed.
 *
 * This harness pins the manifest's side of the contract: enough padding for every shipped model,
 * the border-crop table itself, and the external-data filenames the ONNX graphs reference.
 */

private var failures = 0

private fun check(name: String, condition: Boolean, detail: String = "") {
    if (condition) {
        println("ok: $name")
    } else {
        failures++
        println("FAIL: $name${if (detail.isEmpty()) "" else " — $detail"}")
    }
}

fun main() {
    // 1) The border-crop table is measured, not guessed; pin it so a careless edit fails loudly.
    check("realcugan-2x border crop is 18px", UpscaleBorderCrop.requiredPadding("REAL_CUGAN", 2) == 18)
    check("realcugan-3x border crop is 14px", UpscaleBorderCrop.requiredPadding("REAL_CUGAN", 3) == 14)
    check("waifu2x-2x border crop is 18px", UpscaleBorderCrop.requiredPadding("WAIFU2X", 2) == 18)
    check("realesrgan (no crop) needs no border padding", UpscaleBorderCrop.requiredPadding("REAL_ESRGAN", 4) == 0)
    check("unknown family needs no border padding", UpscaleBorderCrop.requiredPadding("SOMETHING_ELSE", 4) == 0)
    check("family match is case-insensitive", UpscaleBorderCrop.requiredPadding("real_cugan", 2) == 18)

    // 1b) The spec-level gate the model manager enforces at load: below the crop, reject.
    check(
        "spec with padding below its crop reports insufficient",
        !UpscaleModelSpec(
            id = "synthetic", family = "REAL_CUGAN", label = "synthetic", nativeScale = 2, padding = 16,
        ).hasSufficientPadding,
    )
    check(
        "spec exactly at the crop floor passes",
        UpscaleModelSpec(
            id = "synthetic", family = "REAL_CUGAN", label = "synthetic", nativeScale = 2, padding = 18,
        ).hasSufficientPadding,
    )

    val manifestFile = File("app/src/main/assets/upscale_models.json")
    check("manifest asset exists", manifestFile.isFile)
    if (manifestFile.isFile) {
        val root = Json.parseToJsonElement(manifestFile.readText()).jsonObject
        val models = root.getValue("models").jsonArray.map { it.jsonObject }

        // 2) Every shipped model must clear its own border-crop floor, through the real spec type.
        for (m in models) {
            val id = m.getValue("id").jsonPrimitive.content
            val spec = UpscaleModelSpec(
                id = id,
                family = m.getValue("family").jsonPrimitive.content,
                label = m["label"]?.jsonPrimitive?.content ?: id,
                nativeScale = m.getValue("nativeScale").jsonPrimitive.content.toInt(),
                tileSize = m["tileSize"]?.jsonPrimitive?.content?.toIntOrNull() ?: 128,
                padding = m.getValue("padding").jsonPrimitive.content.toInt(),
            )
            check(
                "$id padding ${spec.padding}px >= border crop ${spec.requiredBorderPadding}px",
                spec.hasSufficientPadding,
            )
            val emitted = spec.nativeScale * (spec.tileSize + 2 * spec.padding) -
                2 * spec.nativeScale * spec.requiredBorderPadding
            val needed = spec.nativeScale * spec.tileSize
            check(
                "$id tile emits ${emitted}px >= required ${needed}px",
                emitted >= needed,
            )
        }

        // 3) External-data ONNX pairs must keep the filenames embedded in the .onnx files.
        //    ORT resolves the data path relative to the model file; any other name cannot load.
        val pinnedDataPairs = mapOf(
            "realcugan-2x" to "realcugan-2x-denoise2x.onnx.data",
            "realesrgan-4x" to "realesrgan-anime-fast.onnx.data",
        )
        for ((id, dataName) in pinnedDataPairs) {
            val model = models.firstOrNull { it.getValue("id").jsonPrimitive.content == id }
            check("model $id present", model != null)
            val names = model?.getValue("artifacts")?.jsonArray
                ?.map { it.jsonObject.getValue("name").jsonPrimitive.content }
                .orEmpty()
            check(
                "$id ships external data as '$dataName' (the path embedded in the .onnx)",
                dataName in names,
                "artifacts: $names",
            )
        }
        // Any new external-data artifact must be pinned above deliberately.
        val externalData = models.flatMap { m ->
            m.getValue("artifacts").jsonArray
                .map { it.jsonObject.getValue("name").jsonPrimitive.content }
        }.filter { it.endsWith(".onnx.data") }
        check(
            "no unpinned external-data artifact ($externalData)",
            externalData.toSet() == pinnedDataPairs.values.toSet(),
        )

        // 4) waifu2x's published ONNX export takes a fixed 90x90 input and cannot be tiled.
        val waifuOnnx = models
            .first { it.getValue("id").jsonPrimitive.content == "waifu2x-2x" }
            .getValue("artifacts").jsonArray
            .count { it.jsonObject.getValue("format").jsonPrimitive.content == "ONNX" }
        check("waifu2x-2x ships no fixed-shape ONNX artifact", waifuOnnx == 0)
    }

    if (failures > 0) {
        System.err.println("$failures upscale manifest check(s) failed")
        kotlin.system.exitProcess(1)
    }
    println("UpscaleManifestHarness: all checks passed")
}
