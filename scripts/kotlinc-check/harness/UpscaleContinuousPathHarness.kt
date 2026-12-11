import upscale.core.BackendPref
import upscale.core.ReaderKind
import upscale.core.UpscaleMode
import upscale.policy.ModelCandidate
import upscale.policy.PolicyInput
import upscale.policy.UpscaleConfig
import upscale.policy.UpscalePlan
import upscale.policy.UpscalePolicy
import java.io.File

/** Issue #156: continuous WebGPU pages use the same full-page byte seam as paged pages. */
fun main() {
    val viewer = File("app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/WebGpuViewer.kt").readText()
    val decode = viewer.substringAfter("private suspend fun decodeReaderPage")
        .substringBefore("private fun pageName")
    check("val displayBytes = transformFeatureBytes(page, sourceBytes)" in decode) {
        "The shared page decoder no longer transforms display bytes"
    }
    check("isContinuous" !in decode) {
        "The full-page transform was gated away from continuous pages"
    }
    println("ok: the shared decoder transforms every page, including continuous pages")

    val continuous = File("app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/WebGpuViewerContinuous.kt").readText()
    check("class WebGpuViewerContinuous" in continuous && "WebGpuViewer(activity" in continuous) {
        "Continuous WebGPU no longer inherits the shared decoder"
    }
    println("ok: continuous WebGPU inherits the shared full-page decoder")

    val extension = File("app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/WebGpuBuiltinExtensions.kt").readText()
    check("UpscaleReaderBridge.upscaleDisplayBytes" in extension) {
        "WebGPU upscaling no longer uses the full-page bridge"
    }
    check("readerKind = upscale.core.ReaderKind.WEBGPU" in extension) {
        "WebGPU pages lost their reader-kind identity"
    }
    println("ok: the WebGPU extension invokes the full-page upscaler")

    val plan = UpscalePolicy.plan(
        UpscaleConfig(enabled = true, mode = UpscaleMode.AUTO, backendPref = BackendPref.AUTO),
        PolicyInput(
            readerKind = ReaderKind.WEBGPU,
            isAnimated = false,
            sourceBytes = ByteArray(1024),
            sourceWidth = 1000,
            sourceHeight = 1500,
            targetScale = 2f,
            nativeAvailable = true,
            vulkanAvailable = true,
            npuAvailable = false,
            ncnnAvailable = true,
            onnxAvailable = true,
            modelsFor = { _, _ -> listOf(ModelCandidate("realcugan-2x", 2, "NCNN")) },
            modelReady = { _: String -> true },
        ),
    )
    check(plan.steps.first() is UpscalePlan.Step.Native) { "A normal WebGPU page has no native full-page step" }
    check(plan.steps.last() is UpscalePlan.Step.Simple) { "A normal WebGPU page lost its fallback" }
    println("ok: an ordinary WebGPU page receives native full-page upscaling with fallback")
}
