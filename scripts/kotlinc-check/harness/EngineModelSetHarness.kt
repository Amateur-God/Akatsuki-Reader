import exh.yakuyomi.EngineModelSet
import exh.yakuyomi.RemoteModel

/**
 * Pure-JVM assertions over the model-set policy that decides which files the app installs.
 *
 * The failure this pins: the remote manifest tracks the upstream engine, which replaced the ORT
 * OCR with an NCNN one (models-v4/v5) and added night-reading character segmenters (models-v5).
 * The engine this app bundles still resolves an ORT `.onnx` OCR and knows nothing about the
 * segmenters, so installing the manifest as published left the OCR stage with no model at all —
 * the reader showed a translation that never appeared, and the settings screen reported the
 * installed models as missing.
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

    fun model(role: String, name: String) = RemoteModel(
        role = role,
        name = name,
        url = "https://example.invalid/$name",
        size = 1024,
        sha256 = "0".repeat(64),
    )

    // The upstream models-v5 manifest, as published: NCNN OCR, night-reading segmenters.
    val upstreamV5 = listOf(
        model("detector", "dbnet_detect.ncnn.param"),
        model("detector", "dbnet_detect.ncnn.bin"),
        model("ocr", "ocr_48px_ctc.ncnn.param"),
        model("ocr", "ocr_48px_ctc_mixed.ncnn.param"),
        model("ocr", "ocr_48px_ctc.ncnn.bin"),
        model("inpainter", "mit_aot_fixed512.ncnn.param"),
        model("inpainter", "mit_aot_fixed512.ncnn.bin"),
        model("charseg", "manga_seg_s.ncnn.param"),
        model("charseg", "manga_seg_s.ncnn.bin"),
        model("charseg", "cartoonseg.ncnn.param"),
        model("charseg", "cartoonseg.ncnn.bin"),
    )

    // ---- the pinned set is loadable by the bundled engine ----
    check(
        "every pinned file is loadable",
        EngineModelSet.PINNED.all { EngineModelSet.engineCanLoad(it) },
    )
    check(
        "the pinned set covers every required role",
        EngineModelSet.PINNED.map { it.role }.toSet() == EngineModelSet.REQUIRED_ROLES.toSet(),
    )
    check(
        "the pinned OCR is the ORT model the engine resolves",
        EngineModelSet.PINNED.any { it.role == "ocr" && it.name.endsWith(".onnx") },
    )

    // ---- an upstream manifest falls back to the pinned OCR and drops the segmenters ----
    val reconciled = EngineModelSet.reconcile(upstreamV5)
    val names = reconciled.map { it.name }
    check("the NCNN OCR is not installed", names.none { it.endsWith(".ncnn.param") && it.contains("ocr") })
    check("the ORT OCR is installed", names.any { it == "ocr_int8.onnx" })
    check("the segmenters are not installed", names.none { it.contains("seg") })
    check("the detector is installed", names.any { it == "dbnet_detect.ncnn.param" })
    check("the detector companion is installed", names.any { it == "dbnet_detect.ncnn.bin" })
    check("the inpainter is installed", names.any { it == "mit_aot_fixed512.ncnn.param" })
    check("the inpainter companion is installed", names.any { it == "mit_aot_fixed512.ncnn.bin" })
    check(
        "every required role is covered",
        reconciled.map { it.role }.toSet() == EngineModelSet.REQUIRED_ROLES.toSet(),
    )
    check(
        "every installed file is loadable",
        reconciled.all { EngineModelSet.engineCanLoad(it) },
    )

    // ---- a manifest that ships an ORT OCR keeps it ----
    val withOrt = upstreamV5 + model("ocr", "my_ocr_model.onnx")
    val reconciledOrt = EngineModelSet.reconcile(withOrt)
    check(
        "a loadable OCR from the manifest is used",
        reconciledOrt.any { it.role == "ocr" && it.name == "my_ocr_model.onnx" },
    )
    check(
        "the pinned OCR is not added on top of it",
        reconciledOrt.none { it.name == "ocr_int8.onnx" },
    )

    // ---- a detector without its companion cannot replace the pinned pair ----
    val halfDetector = listOf(model("detector", "dbnet_detect.ncnn.param"))
    val reconciledHalf = EngineModelSet.reconcile(halfDetector)
    check(
        "a detector without its .bin falls back to the pinned pair",
        reconciledHalf.any { it.name == "dbnet_detect.ncnn.param" } &&
            reconciledHalf.any { it.name == "dbnet_detect.ncnn.bin" },
    )

    // ---- an empty manifest falls back entirely ----
    val empty = EngineModelSet.reconcile(emptyList())
    check("an empty manifest falls back to the pinned set", empty.map { it.name } == EngineModelSet.PINNED.map { it.name })

    println("ok: $passed model-set policy cases")
}
