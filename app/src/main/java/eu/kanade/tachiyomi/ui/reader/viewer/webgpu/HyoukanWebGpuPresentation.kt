// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import ca.mpreg.webgpuviewer.filter.FilterBrightnessContrast
import ca.mpreg.webgpuviewer.filter.FilterGrayscale
import ca.mpreg.webgpuviewer.filter.FilterHlg
import ca.mpreg.webgpuviewer.filter.FilterLut3d
import ca.mpreg.webgpuviewer.filter.FilterSharpen
import ca.mpreg.webgpuviewer.renderer.ArtCnnImageFilter
import ca.mpreg.webgpuviewer.renderer.WebGpuRenderer
import ca.mpreg.webgpuviewer.transition.TransitionNone
import ca.mpreg.webgpuviewer.transition.TransitionNoneVertical
import eu.kanade.tachiyomi.util.system.isDebugBuildType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.util.WeakHashMap

internal const val EINK_MIN_CONTRAST = 1.15f

internal fun effectiveContrast(contrast: Float, einkPreset: Boolean): Float =
    if (einkPreset) maxOf(contrast, EINK_MIN_CONTRAST) else contrast

internal fun isBrightnessContrastActive(brightness: Float, contrast: Float): Boolean =
    brightness != 0f || contrast != 1f

internal fun isSharpenActive(amount: Float): Boolean = amount > 0f

internal fun isLutActive(hasLut: Boolean, intensity: Float, preset: String): Boolean =
    hasLut && intensity > 0f && preset != WEBGPU_LUT_PRESET_NONE

internal class HyoukanPresentationState {
    val brightness = FilterBrightnessContrast()
    val sharpen = FilterSharpen()
    val hlg = FilterHlg()
    val grayscale = FilterGrayscale()
    val lut = FilterLut3d()
    val dark = WebGpuDarkModeFilter()
    var artCnn: ArtCnnImageFilter? = null
    var lutKey: String? = null
    var lutGeneration = 0
    var lutJob: Job? = null
    // Only the compare switch changes which image a translated page selects.
    var compareTranslation: Boolean? = null
}

private val presentationStates = WeakHashMap<WebGpuViewer, HyoukanPresentationState>()

@Synchronized
private fun presentationState(viewer: WebGpuViewer): HyoukanPresentationState =
    presentationStates.getOrPut(viewer) { HyoukanPresentationState() }

/** Installs independent preference flows; none of these controls edit Mihon's settings snapshots. */
internal fun WebGpuViewer.installHyoukanPresentation() {
    applyHyoukanPresentation()
    val flows = listOf<Flow<*>>(
        readerPreferences.webgpuPageOffset().changes(),
        readerPreferences.webgpuDarkMode().changes(),
        readerPreferences.webgpuDarkModeAmoled().changes(),
        readerPreferences.webgpuDarkModeTolerance().changes(),
        readerPreferences.webgpuDarkModeChunkRange().changes(),
        readerPreferences.webgpuFastRender().changes(),
        readerPreferences.webgpuArtCnnUpscaler().changes(),
        readerPreferences.webgpuBrightness().changes(),
        readerPreferences.webgpuContrast().changes(),
        readerPreferences.webgpuSharpen().changes(),
        readerPreferences.webgpuHlg().changes(),
        readerPreferences.webgpuHlgExposure().changes(),
        readerPreferences.webgpuLutPreset().changes(),
        readerPreferences.webgpuLutCustomPath().changes(),
        readerPreferences.webgpuLutIntensity().changes(),
        readerPreferences.webgpuCompareTranslation().changes(),
        readerPreferences.webgpuPerfHud().changes(),
        readerPreferences.webgpuEinkPreset().changes(),
    )
    flows.forEach { flow ->
        scope.launch { flow.collect { applyHyoukanPresentation() } }
    }
}

internal fun WebGpuViewer.applyHyoukanPresentation() {
    val state = presentationState(this)
    val brightness = readerPreferences.webgpuBrightness().get() / 100f
    val contrast = effectiveContrast(
        readerPreferences.webgpuContrast().get() / 100f,
        readerPreferences.webgpuEinkPreset().get(),
    )
    val eink = readerPreferences.webgpuEinkPreset().get()
    state.dark.amoled = readerPreferences.webgpuDarkModeAmoled().get()
    state.dark.tolerance = readerPreferences.webgpuDarkModeTolerance().get() / 100f
    state.dark.chunkRange = readerPreferences.webgpuDarkModeChunkRange().get() / 100f
    state.dark.enabled = readerPreferences.webgpuDarkMode().get()
    state.brightness.brightness = brightness
    state.brightness.contrast = contrast
    state.brightness.enabled = isBrightnessContrastActive(brightness, contrast)
    state.sharpen.amount = readerPreferences.webgpuSharpen().get() / 100f
    state.sharpen.enabled = isSharpenActive(state.sharpen.amount)
    state.hlg.exposure = readerPreferences.webgpuHlgExposure().get() / 100f
    state.hlg.enabled = readerPreferences.webgpuHlg().get()
    state.grayscale.saturation = if (eink) 0f else 1f
    state.grayscale.enabled = eink
    state.lut.intensity = readerPreferences.webgpuLutIntensity().get() / 100f
    resolveHyoukanLut(state)
    val lutActive = isLutActive(
        state.lut.lut != null,
        state.lut.intensity,
        readerPreferences.webgpuLutPreset().get(),
    )
    val desired = buildList {
        if (state.brightness.enabled) add(state.brightness)
        if (state.sharpen.enabled) add(state.sharpen)
        if (state.hlg.enabled) add(state.hlg)
        if (lutActive) add(state.lut)
        if (state.grayscale.enabled) add(state.grayscale)
        if (state.dark.enabled) add(state.dark)
    }
    if (viewerState.filters.filters != desired) {
        viewerState.filters.filters = desired
    } else {
        viewerState.invalidate()
    }

    syncArtCnnFilter(state)
    viewerState.enableTiles = !readerPreferences.webgpuFastRender().get() && WebGpuRenderer.tileCacheUsable
    if (eink) viewerState.transition = if (isVertical) TransitionNoneVertical else TransitionNone
    WebGpuRenderer.offsetX = readerPreferences.webgpuPageOffset().get() / 100f * 0.5f
    WebGpuRenderer.profilingEnabled = readerPreferences.webgpuPerfHud().get() && isDebugBuildType
    // Rescanning every translation spread on each preference tick (a slider sends one per step)
    // is wasted work: only the compare switch changes what those spreads select.
    val compareTranslation = readerPreferences.webgpuCompareTranslation().get()
    if (state.compareTranslation != compareTranslation) {
        state.compareTranslation = compareTranslation
        applyTranslationCompare()
    }
}

internal fun WebGpuViewer.syncArtCnnFilter(state: HyoukanPresentationState = presentationState(this)) {
    val wanted = readerPreferences.webgpuArtCnnUpscaler().get()
    if (wanted && state.artCnn == null) state.artCnn = ArtCnnImageFilter()
    val withoutArtCnn = viewerState.imageFilters.filterNot { it is ArtCnnImageFilter }
    val desired = if (wanted) withoutArtCnn + listOfNotNull(state.artCnn) else withoutArtCnn
    if (viewerState.imageFilters != desired) viewerState.imageFilters = desired
    if (!wanted) state.artCnn = null
}

private fun WebGpuViewer.resolveHyoukanLut(state: HyoukanPresentationState) {
    val preset = readerPreferences.webgpuLutPreset().get()
    val path = readerPreferences.webgpuLutCustomPath().get()
    val key = "$preset|$path"
    if (state.lutKey == key) return
    state.lutKey = key
    state.lutJob?.cancel()
    val generation = ++state.lutGeneration
    if (preset == WEBGPU_LUT_PRESET_NONE) {
        state.lut.lut = null
        return
    }
    val builtIn = webgpuBuiltInLut(preset)
    if (builtIn != null) {
        state.lut.lut = builtIn
        return
    }
    if (preset != WEBGPU_LUT_PRESET_CUSTOM || path.isBlank()) {
        state.lut.lut = null
        return
    }
    state.lut.lut = null
    state.lutJob = scope.launch(Dispatchers.IO) {
        val parsed = runCatching { webgpuParseCustomLut(path) }.getOrNull()
        if (generation != state.lutGeneration) return@launch
        state.lut.lut = parsed
        applyHyoukanPresentation()
    }
}

internal fun WebGpuViewer.destroyHyoukanPresentation() {
    val state = presentationState(this)
    state.lutJob?.cancel()
    state.lutGeneration++
    WebGpuRenderer.offsetX = 0f
    WebGpuRenderer.profilingEnabled = false
    synchronized(presentationStates) { presentationStates.remove(this) }
}
// KMK <--
