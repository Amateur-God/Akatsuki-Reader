import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import upscale.core.BackendPref
import upscale.core.ModelFamily
import upscale.core.ReaderKind
import upscale.core.SimpleAlgo
import upscale.core.UpscaleMode
import upscale.core.UpscalePreset
import upscale.identity.UpscaleIdentity
import upscale.policy.ModelCandidate
import upscale.policy.PolicyInput
import upscale.policy.UpscaleEnablement
import upscale.policy.UpscaleConfig
import upscale.policy.UpscalePlan
import upscale.policy.UpscalePolicy
import upscale.status.UpscaleStatusHub

/**
 * Pure-JVM assertions over the upscaling spine's three decision-bearing files: the identity
 * hashing (cache-key correctness), the policy planner (gate + ordering), and the status hub
 * (transition + totals). No Android, no JNI; the same sources the app runs are compiled here.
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

    // ---- effectiveScale: clamping and preset adjustment ----
    check("factor 2/BALANCED is 2x", UpscalePolicy.effectiveScale(2f, UpscalePreset.BALANCED) == 2f)
    check("FAST pins 1.5x", UpscalePolicy.effectiveScale(4f, UpscalePreset.FAST) == 1.5f)
    check("HIGH multiplies 2x by 1.2", UpscalePolicy.effectiveScale(2f, UpscalePreset.HIGH) == 2.4f)
    check("HIGH clamps at 4x", UpscalePolicy.effectiveScale(4f, UpscalePreset.HIGH) == 4f)
    check("near-identity is 0", UpscalePolicy.effectiveScale(1.005f, UpscalePreset.BALANCED) == 0f)
    check("NaN falls back to 2x", UpscalePolicy.effectiveScale(Float.NaN, UpscalePreset.BALANCED) == 2f)
    check("over-4 clamps to 4x", UpscalePolicy.effectiveScale(9f, UpscalePreset.BALANCED) == 4f)

    // ---- plan: gates ----
    fun input(
        readerKind: ReaderKind = ReaderKind.PAGER,
        animated: Boolean = false,
        bytes: ByteArray = ByteArray(1024),
        width: Int = 1000,
        height: Int = 1500,
        native: Boolean = true,
        vulkan: Boolean = true,
        npu: Boolean = false,
        ncnn: Boolean = true,
        onnx: Boolean = true,
        models: List<ModelCandidate> = listOf(ModelCandidate("realcugan-2x", 2, "NCNN")),
        ready: (String) -> Boolean = { true },
    ) = PolicyInput(
        readerKind = readerKind,
        isAnimated = animated,
        sourceBytes = bytes,
        sourceWidth = width,
        sourceHeight = height,
        targetScale = 2f,
        nativeAvailable = native,
        vulkanAvailable = vulkan,
        npuAvailable = npu,
        ncnnAvailable = ncnn,
        onnxAvailable = onnx,
        modelsFor = { _, format -> models.filter { it.format == format } },
        modelReady = ready,
    )

    val disabled = UpscaleConfig(enabled = false)
    val disabledPlan = UpscalePolicy.plan(disabled, input())
    check("disabled plan is empty", disabledPlan.isEmpty)
    check("disabled plan carries the reason", disabledPlan.skipReason == "upscaling disabled")

    // ---- enablement: global -> per-manga -> category -> default ----
    check(
        "global off wins over every opt-in",
        !UpscaleEnablement.resolve(
            UpscaleConfig(enabled = false, defaultForNewEntries = true, perMangaOverride = { true }),
            mangaId = 1L,
            categoryOverride = true,
        ),
    )
    check(
        "per-manga opt-in beats category opt-out and default off",
        UpscaleEnablement.resolve(
            UpscaleConfig(enabled = true, defaultForNewEntries = false, perMangaOverride = { true }),
            mangaId = 1L,
            categoryOverride = false,
        ),
    )
    check(
        "per-manga opt-out beats category opt-in and default on",
        !UpscaleEnablement.resolve(
            UpscaleConfig(enabled = true, defaultForNewEntries = true, perMangaOverride = { false }),
            mangaId = 1L,
            categoryOverride = true,
        ),
    )
    check(
        "category opt-in beats default off",
        UpscaleEnablement.resolve(
            UpscaleConfig(enabled = true, defaultForNewEntries = false, perMangaOverride = { null }),
            mangaId = 1L,
            categoryOverride = true,
        ),
    )
    check(
        "category opt-out beats default on",
        !UpscaleEnablement.resolve(
            UpscaleConfig(enabled = true, defaultForNewEntries = true, perMangaOverride = { null }),
            mangaId = 1L,
            categoryOverride = false,
        ),
    )
    check(
        "unset overrides inherit default on",
        UpscaleEnablement.resolve(
            UpscaleConfig(enabled = true, defaultForNewEntries = true, perMangaOverride = { null }),
            mangaId = 1L,
            categoryOverride = null,
        ),
    )
    check(
        "unset overrides inherit default off",
        !UpscaleEnablement.resolve(
            UpscaleConfig(enabled = true, defaultForNewEntries = false, perMangaOverride = { null }),
            mangaId = 1L,
            categoryOverride = null,
        ),
    )

    val enabledConfig = UpscaleConfig(enabled = true)
    val animatedPlan = UpscalePolicy.plan(enabledConfig, input(animated = true))
    check("animated images are skipped", animatedPlan.isEmpty && animatedPlan.skipReason == "animated image")

    val nearIdentity = UpscaleConfig(enabled = true, factor = 1.005f)
    check("near-identity skipped", UpscalePolicy.plan(nearIdentity, input()).skipReason == "near-identity scale")

    val hugePlan = UpscalePolicy.plan(enabledConfig, input(bytes = ByteArray(UpscalePolicy.MAX_INPUT_BYTES + 1)))
    check("byte cap skipped", hugePlan.skipReason == "bytes over cap")

    // ---- plan: mode composition ----
    val simple = UpscalePolicy.plan(UpscaleConfig(enabled = true, mode = UpscaleMode.SIMPLE), input())
    check("SIMPLE is one resample step", simple.steps.single() is UpscalePlan.Step.Simple)

    val auto = UpscalePolicy.plan(
        UpscaleConfig(enabled = true, mode = UpscaleMode.AUTO, backendPref = BackendPref.AUTO),
        input(),
    )
    check("AUTO starts with a native step", auto.steps.first() is UpscalePlan.Step.Native)
    check("AUTO ends with the resample fallback", auto.steps.last() is UpscalePlan.Step.Simple)

    val webgpu = UpscalePolicy.plan(enabledConfig, input(readerKind = ReaderKind.WEBGPU))
    check("WebGPU pages use the full-page native planner", webgpu.steps.first() is UpscalePlan.Step.Native)
    check("WebGPU pages retain the ordinary fallback", webgpu.steps.last() is UpscalePlan.Step.Simple)

    val nativeOnly = UpscalePolicy.plan(
        UpscaleConfig(enabled = true, mode = UpscaleMode.NATIVE, backendPref = BackendPref.AUTO),
        input(),
    )
    check("NATIVE has no simple fallback", nativeOnly.steps.all { it is UpscalePlan.Step.Native })

    // ---- plan: backend ordering and probes ----
    val noVulkan = UpscalePolicy.plan(
        UpscaleConfig(enabled = true, mode = UpscaleMode.NATIVE, backendPref = BackendPref.AUTO),
        input(vulkan = false),
    )
    val noVulkanBackends = noVulkan.steps.filterIsInstance<UpscalePlan.Step.Native>().map { it.backendPref }
    check("no-vulkan plan skips VULKAN", BackendPref.VULKAN !in noVulkanBackends)
    check("no-vulkan plan keeps CPU", BackendPref.CPU in noVulkanBackends)

    val bothModelFormats = listOf(
        ModelCandidate("realcugan-2x", 2, "NCNN"),
        ModelCandidate("realcugan-2x-onnx", 2, "ONNX"),
    )
    val x86Auto = UpscalePolicy.plan(
        UpscaleConfig(enabled = true, mode = UpscaleMode.AUTO, backendPref = BackendPref.AUTO),
        input(vulkan = false, npu = false, ncnn = false, onnx = true, models = bothModelFormats),
    )
    val x86Native = x86Auto.steps.filterIsInstance<UpscalePlan.Step.Native>()
    check("x86 Auto goes directly to CPU ONNX", x86Native.map { it.format } == listOf("ONNX"))
    check("x86 Auto does not plan a dead NCNN step", x86Native.none { it.format == "NCNN" })
    check("x86 Auto retains simple fallback", x86Auto.steps.last() is UpscalePlan.Step.Simple)

    val armAuto = UpscalePolicy.plan(
        UpscaleConfig(enabled = true, mode = UpscaleMode.AUTO, backendPref = BackendPref.AUTO),
        input(vulkan = false, npu = false, ncnn = true, onnx = false, models = bothModelFormats),
    )
    val armNative = armAuto.steps.filterIsInstance<UpscalePlan.Step.Native>()
    check("ARM Auto retains CPU NCNN", armNative.map { it.format } == listOf("NCNN"))
    check("ARM Auto does not plan an absent ONNX step", armNative.none { it.format == "ONNX" })

    val npuPlan = UpscalePolicy.plan(
        UpscaleConfig(enabled = true, mode = UpscaleMode.NATIVE, backendPref = BackendPref.NPU),
        input(
            npu = true,
            models = listOf(ModelCandidate("realcugan-2x", 2, "ONNX")),
        ),
    )
    check(
        "NPU resolves the ONNX candidate",
        (npuPlan.steps.first() as UpscalePlan.Step.Native).format == "ONNX",
    )

    val notReady = UpscalePolicy.plan(
        UpscaleConfig(enabled = true, mode = UpscaleMode.NATIVE, backendPref = BackendPref.AUTO),
        input(ready = { false }),
    )
    check("not-ready models leave no native steps", notReady.steps.isEmpty())
    check(
        "NATIVE with no native runtime is skipped up front",
        UpscalePolicy.plan(UpscaleConfig(enabled = true, mode = UpscaleMode.NATIVE), input(native = false)).skipReason ==
            "no native runtime",
    )
    check(
        "AUTO with no native runtime falls through to the resample",
        UpscalePolicy.plan(UpscaleConfig(enabled = true, mode = UpscaleMode.AUTO), input(native = false)).steps ==
            listOf(UpscalePlan.Step.Simple(SimpleAlgo.BICUBIC)),
    )

    // ---- identity: cache keys ----
    val a = "page-a".toByteArray()
    val b = "page-b".toByteArray()
    val keyA = UpscaleIdentity.nativeKey(a, 2f, "realcugan-2x", "BALANCED", "VULKAN", "NCNN", listOf("p:abc", "b:def"))
    val keyA2 = UpscaleIdentity.nativeKey(a, 2f, "realcugan-2x", "BALANCED", "VULKAN", "NCNN", listOf("p:abc", "b:def"))
    val keyB = UpscaleIdentity.nativeKey(b, 2f, "realcugan-2x", "BALANCED", "VULKAN", "NCNN", listOf("p:abc", "b:def"))
    val keyModel = UpscaleIdentity.nativeKey(a, 2f, "realesrgan-2x", "BALANCED", "VULKAN", "NCNN", listOf("p:abc", "b:def"))
    val keyArtifacts = UpscaleIdentity.nativeKey(a, 2f, "realcugan-2x", "BALANCED", "VULKAN", "NCNN", listOf("p:abc", "b:dead"))
    val keyFactor = UpscaleIdentity.nativeKey(a, 3f, "realcugan-2x", "BALANCED", "VULKAN", "NCNN", listOf("p:abc", "b:def"))
    check("identity is deterministic", keyA == keyA2)
    check("different bytes → different key", keyA != keyB)
    check("different model → different key", keyA != keyModel)
    check("different artifact hash → different key", keyA != keyArtifacts)
    check("different factor → different key", keyA != keyFactor)
    check(
        "channel-order corrections invalidate pages cached with swapped channels",
        UpscaleIdentity.KEY_VERSION == "upscale-cache-v5",
    )
    check("one-core inference stays single threaded", upscale.policy.upscaleNativeWorkerThreads(1) == 1)
    check("dual-core inference leaves a UI core", upscale.policy.upscaleNativeWorkerThreads(2) == 1)
    check("quad-core inference leaves render headroom", upscale.policy.upscaleNativeWorkerThreads(4) == 2)
    check("eight-core inference is capped", upscale.policy.upscaleNativeWorkerThreads(8) == 4)
    check("large-core inference remains capped", upscale.policy.upscaleNativeWorkerThreads(32) == 4)

    val simpleKey = UpscaleIdentity.simpleKey(a, 2f, "BICUBIC", "SIMPLE")
    val simpleKeyAlgo = UpscaleIdentity.simpleKey(a, 2f, "NEAREST", "SIMPLE")
    val simpleKeySame = UpscaleIdentity.simpleKey(a, 2f, "BICUBIC", "SIMPLE")
    check("simple key deterministic", simpleKey == simpleKeySame)
    check("algo changes the simple key", simpleKey != simpleKeyAlgo)
    check("native and simple key spaces do not collide", UpscaleIdentity.simpleKey(a, 2f, "BICUBIC", "SIMPLE") != keyA)
    check("keys are hex digests", keyA.length == 64 && keyA.all { it.isDigit() || it in 'a'..'f' })

    // ---- status hub: transitions, events, totals ----
    runBlocking {
        val hub = UpscaleStatusHub()
        var served: UpscaleStatusHub.Event.Served? = null
        // Subscribe first and yield, so the SharedFlow collector is attached before the
        // event fires — SharedFlow has no replay, and a later subscribe would miss it.
        val collector = launch {
            hub.events.collect { event ->
                if (event is UpscaleStatusHub.Event.Served) served = event
            }
        }
        kotlinx.coroutines.yield()

        hub.markRunning(1L, 2L, 3, "ncnn")
        val runningChapter = hub.chapters.value[1L to 2L]
        check("running marks the page", runningChapter?.pages?.get(3)?.state == UpscaleStatusHub.PageState.RUNNING)

        hub.markDone(1L, 2L, 3, "ncnn", "realcugan-2x", elapsedMs = 42, fromCache = false)
        // The controller, not the hub, emits Served events — mirror it here so the event
        // subscriber path is exercised too.
        hub.tryEmit(
            UpscaleStatusHub.Event.Served(
                mangaId = 1L, chapterId = 2L, pageIndex = 3, backendId = "ncnn",
                modelId = "realcugan-2x", cacheKey = "key", elapsedMs = 42, prefetched = false,
            ),
        )
        val doneChapter = hub.chapters.value[1L to 2L]
        val donePage = doneChapter?.pages?.get(3)
        check("done page is Done", donePage?.state == UpscaleStatusHub.PageState.DONE)
        check("done records model", donePage?.modelId == "realcugan-2x")
        check("done records elapsed", donePage?.elapsedMs == 42L)

        hub.markFellBack(1L, 2L, 4, "ncnn", "ort", "backend not ready")
        hub.markFellBack(1L, 2L, 4, "ort", "simple", "backend not ready")
        hub.markFailed(1L, 2L, 5, "ort", "every step failed")

        val totals = hub.totals.value
        check("served counted", totals.served == 1)
        check("servedFromCache not counted as inference", totals.servedFromCache == 0)
        check("fallbacks counted", totals.fellBack == 2)
        check("failures counted", totals.failed == 1)
        check("inference time recorded", totals.totalInferenceMs >= 42L)

        // The emission resumes the suspended collector on this dispatcher's queue; a yield
        // lets it run and record the event before we cancel it.
        kotlinx.coroutines.yield()
        collector.cancel()
        check("Served event carries page and model", served?.mangaId == 1L && served?.modelId == "realcugan-2x")
        check("Served event is a display serve", served?.prefetched == false)
        check("Served event carries the cache key", served?.cacheKey == "key")
        check("Served event carries elapsed", served?.elapsedMs == 42L)

        // A run that declares its page total gets a determinate progress ring, and the
        // producer's own count drives it: the page map is capped for the HUD, so counting it
        // froze the ring at the cap for any long chapter.
        check("no total, no progress", hub.chapterStatus(7L, 8L)?.progressPercent == null)
        hub.markTotal(7L, 8L, total = 4)
        check("declared total starts at zero", hub.chapterStatus(7L, 8L)?.progressPercent == 0)
        hub.markProgress(7L, 8L, 1)
        check("reported progress advances the ring", hub.chapterStatus(7L, 8L)?.progressPercent == 25)
        hub.markDone(7L, 8L, 0, "ncnn", null, 1, fromCache = false)
        check("a page mark alone does not advance the ring", hub.chapterStatus(7L, 8L)?.progressPercent == 25)
        hub.markProgress(7L, 8L, 3)
        check("reported progress is independent of page states", hub.chapterStatus(7L, 8L)?.progressPercent == 75)
        hub.markProgress(7L, 8L, 5)
        check("progress is capped", hub.chapterStatus(7L, 8L)?.progressPercent == 100)
        hub.markTotal(7L, 8L, total = 4)
        check("a new run resets the ring", hub.chapterStatus(7L, 8L)?.progressPercent == 0)
        // A run longer than the HUD keeps can still show a finished ring.
        hub.markTotal(9L, 10L, total = 200)
        repeat(100) { index -> hub.markDone(9L, 10L, index, "ncnn", null, 1, fromCache = false) }
        hub.markProgress(9L, 10L, 200)
        check("a run past the HUD page cap still completes", hub.chapterStatus(9L, 10L)?.progressPercent == 100)
        hub.markTotal(7L, 8L, total = 0)
        check("clearing the total hides the ring", hub.chapterStatus(7L, 8L)?.progressPercent == null)
        check("pages stay for the HUD", hub.chapterStatus(7L, 8L)?.upscaledCount == 1)

        hub.clear()
        check("clear resets totals", hub.totals.value.served == 0)
        check("clear resets chapters", hub.chapters.value.isEmpty())
    }

    println("UpscaleSpineHarness: $passed assertions passed")
}
