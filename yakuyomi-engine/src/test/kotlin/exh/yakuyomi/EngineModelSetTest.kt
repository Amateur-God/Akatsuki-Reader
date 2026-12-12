package exh.yakuyomi

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * The model-set policy the app installs against.
 *
 * The remote manifest tracks the upstream engine, which replaced the ORT OCR with an NCNN one
 * (models-v4/v5) and added night-reading character segmenters (models-v5). The engine bundled
 * here still resolves an ORT `.onnx` OCR and knows nothing about the segmenters, so installing
 * the manifest as published left the OCR stage with no model at all: the reader showed a
 * translation that never appeared, and the settings screen reported the installed models as
 * missing.
 */
@Execution(ExecutionMode.CONCURRENT)
class EngineModelSetTest {

    private fun model(role: String, name: String) = RemoteModel(
        role = role,
        name = name,
        url = "https://example.invalid/$name",
        size = 1024,
        sha256 = "0".repeat(64),
    )

    private val upstreamV5 = listOf(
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

    @Test
    fun `every pinned file is loadable by the bundled engine`() {
        EngineModelSet.PINNED.all { EngineModelSet.engineCanLoad(it) } shouldBe true
    }

    @Test
    fun `the pinned set covers every required role`() {
        EngineModelSet.PINNED.map { it.role }.toSet() shouldBe EngineModelSet.REQUIRED_ROLES.toSet()
    }

    @Test
    fun `the upstream manifest falls back to the ORT OCR`() {
        val names = EngineModelSet.reconcile(upstreamV5).map { it.name }
        names.any { it == "ocr_int8.onnx" } shouldBe true
        names.none { it.contains("ocr") && it.endsWith(".ncnn.param") } shouldBe true
    }

    @Test
    fun `the night-reading segmenters are not installed`() {
        EngineModelSet.reconcile(upstreamV5).map { it.name }.none { it.contains("seg") } shouldBe true
    }

    @Test
    fun `the reconciled set is loadable and covers every required role`() {
        val reconciled = EngineModelSet.reconcile(upstreamV5)
        reconciled.all { EngineModelSet.engineCanLoad(it) } shouldBe true
        reconciled.map { it.role }.toSet() shouldBe EngineModelSet.REQUIRED_ROLES.toSet()
    }

    @Test
    fun `a manifest with a loadable OCR keeps it`() {
        val reconciled = EngineModelSet.reconcile(upstreamV5 + model("ocr", "my_ocr_model.onnx"))
        reconciled.any { it.name == "my_ocr_model.onnx" } shouldBe true
        reconciled.none { it.name == "ocr_int8.onnx" } shouldBe true
    }

    @Test
    fun `a detector without its companion falls back to the pinned pair`() {
        val reconciled = EngineModelSet.reconcile(listOf(model("detector", "dbnet_detect.ncnn.param")))
        reconciled.any { it.name == "dbnet_detect.ncnn.param" } shouldBe true
        reconciled.any { it.name == "dbnet_detect.ncnn.bin" } shouldBe true
    }

    @Test
    fun `an empty manifest falls back entirely`() {
        EngineModelSet.reconcile(emptyList()).map { it.name } shouldBe EngineModelSet.PINNED.map { it.name }
    }
}
