package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.File

/**
 * The reader has no Compose UI test runner, so these tests pin the panel's source-level ownership
 * contract. ReadingModePage owns the existing reader rows; the Mihon panel adds only v60 controls.
 */
@Execution(ExecutionMode.CONCURRENT)
class WebGpuSettingsPanelTest {

    private val panel = source(WEBGPU_SETTINGS).substringBefore(SHADER_HELPERS)
    private val readingModePage = source(READING_MODE_PAGE)
    private val preferences = source(READER_PREFERENCES)
    private val settingsViewModel = source(READER_SETTINGS_VIEW_MODEL)
    private val readerActivity = source(READER_ACTIVITY)

    @Test
    fun `upstream panel does not repeat shared reader rows`() {
        val duplicatedRows = listOf(
            "pref_category_for_this_series",
            "pref_category_reading_mode",
            "pref_dual_page_view",
            "pref_continuous_minwidth",
            "pref_continuous_gap",
            "pref_webtoon_disable_zoom_out",
            "rotation_type",
            "pref_viewer_nav",
            "pref_read_with_tapping_inverted",
            "pref_image_scale_type",
            "pref_zoom_start",
            "pref_crop_borders",
            "pref_landscape_zoom",
            "pref_navigate_pan",
            "pref_cutout_mode",
            "pref_transition_animation",
        )

        duplicatedRows.forEach { row -> panel shouldNotContain "MR.strings.$row" }
        panel shouldNotContain "preferences.dualPageView"
    }

    @Test
    fun `v60-specific controls remain available`() {
        val retainedRows = listOf(
            "pref_crop_instead_of_zoom",
            "pref_disable_double_tap_gestures",
            "pref_fast_rendering_only",
            "pref_hold_until_final",
            "pref_image_filters",
            "pref_tile_filters",
            "pref_upscaler",
            "pref_downscaler",
        )

        retainedRows.forEach { row -> panel shouldContain "MR.strings.$row" }
        panel shouldContain "WebGpuShaders.prune"
    }

    @Test
    fun `existing preference functions have no duplicate property facades`() {
        val aliases = listOf(
            "continuousMinWidth",
            "continuousGap",
            "webtoonDisableZoomOut",
            "navigationModePager",
            "pagerNavInverted",
            "imageScaleType",
            "zoomStart",
            "cropBorders",
            "landscapeZoom",
            "navigateToPan",
            "cutoutMode",
            "cutoutModeDual",
            "transitionAnimation",
            "transitionAnimationDual",
        )

        aliases.forEach { name -> preferences shouldNotContain "val $name get() = $name()" }
        preferences shouldNotContain "\"pref_dual_page_view\""
        preferences shouldNotContain "ImageScaleTypeWebGpuViewer"
    }

    @Test
    fun `existing WebGPU keys have one declaration`() {
        val keys = listOf(
            "webgpu_transition_animation",
            "webgpu_dual_transition_animation",
            "webgpu_cutout_mode",
            "webgpu_dual_cutout_mode",
            "webgpu_continuous_minwidth",
            "webgpu_continuous_gap",
        )

        keys.forEach { key ->
            Regex(""""$key"""").findAll(preferences).count() shouldBe 1
        }
    }

    @Test
    fun `settings view model has no duplicate WebGPU snapshot proxies`() {
        val proxies = listOf(
            "fallbackWebGpuSettings",
            "val general = viewerFlow",
            "val paged = viewerFlow",
            "val longStrip = viewerFlow",
            "val webgpuPaged = viewerFlow",
            "val webgpuLongStrip = viewerFlow",
            "val readingMode = readerState",
            "fun setReadingMode",
            "fun setOrientation",
            "resolveReadingMode",
        )

        proxies.forEach { proxy -> settingsViewModel shouldNotContain proxy }
        readerActivity shouldNotContain "resolveReadingMode ="
    }

    @Test
    fun `reader page installs the narrowed panel once`() {
        Regex("UpstreamWebGpuViewerSettings\\(").findAll(readingModePage).count() shouldBe 1
        readingModePage shouldContain "showCropInsteadOfZoom = !isDual"
        readingModePage shouldContain "webgpuResolved.type is ReadingMode.ViewerType.Pager"
    }

    private fun source(relativePath: String): String {
        val fromAppModule = File(relativePath)
        val fromRepositoryRoot = File("app/$relativePath")
        return when {
            fromAppModule.exists() -> fromAppModule
            fromRepositoryRoot.exists() -> fromRepositoryRoot
            else -> error("Cannot locate $relativePath")
        }.readText()
    }

    private companion object {
        const val WEBGPU_SETTINGS =
            "src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/WebGpuViewerSettings.kt"
        const val READING_MODE_PAGE = "src/main/java/eu/kanade/presentation/reader/settings/ReadingModePage.kt"
        const val READER_PREFERENCES = "src/main/java/eu/kanade/tachiyomi/ui/reader/setting/ReaderPreferences.kt"
        const val READER_SETTINGS_VIEW_MODEL =
            "src/main/java/eu/kanade/tachiyomi/ui/reader/setting/ReaderSettingsViewModel.kt"
        const val READER_ACTIVITY = "src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderActivity.kt"
        const val SHADER_HELPERS = "/** Imports into [pref]"
    }
}
