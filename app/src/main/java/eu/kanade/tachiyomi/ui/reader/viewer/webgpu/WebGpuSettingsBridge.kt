// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import eu.kanade.tachiyomi.ui.reader.setting.GeneralSettings
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.viewer.LongStripSettings
import eu.kanade.tachiyomi.ui.reader.viewer.NavigationSettings
import eu.kanade.tachiyomi.ui.reader.viewer.PagedSettings
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import tachiyomi.core.common.preference.Preference

/**
 * Adapts this fork's function-based preferences to Mihon's immutable settings snapshots.
 *
 * This is deliberately outside `upstream/`: Mihon can change its reader settings models without
 * this fork migrating its entire reader settings architecture. Stored keys and defaults remain the
 * compatibility contract. Each flow starts eagerly because the upstream viewer reads `.value`
 * before it starts collecting changes.
 */
internal class WebGpuSettingsBridge(
    private val preferences: ReaderPreferences,
    scope: CoroutineScope,
    private val continuous: Boolean,
    private val continuousVertical: Boolean,
) {

    val general: StateFlow<GeneralSettings> = settings(
        scope,
        listOf(
            preferences.readerTheme(),
            preferences.keepScreenOn(),
            preferences.grayscale(),
            preferences.invertedColors(),
            preferences.fullscreen(),
            preferences.drawUnderCutout(),
            preferences.readWithLongTap(),
            preferences.pageTransitionsPager(),
            preferences.pageTransitionsWebtoon(),
            preferences.doubleTapAnimSpeed(),
            preferences.readWithVolumeKeys(),
            preferences.readWithVolumeKeysInverted(),
            preferences.alwaysShowChapterTransition(),
            preferences.showNavigationOverlayOnStart(),
        ),
    ) {
        GeneralSettings(
            theme = ReaderPreferences.ReaderTheme.fromValue(readerTheme().get()),
            keepScreenOn = keepScreenOn().get(),
            grayscale = grayscale().get(),
            invertedColors = invertedColors().get(),
            fullscreen = fullscreen().get(),
            drawUnderCutout = drawUnderCutout().get(),
            longTapEnabled = readWithLongTap().get(),
            usePageTransitions = if (continuous) pageTransitionsWebtoon().get() else pageTransitionsPager().get(),
            doubleTapAnimDuration = doubleTapAnimSpeed().get(),
            volumeKeysEnabled = readWithVolumeKeys().get(),
            volumeKeysInverted = readWithVolumeKeysInverted().get(),
            alwaysShowChapterTransition = alwaysShowChapterTransition().get(),
            navigationOverlayOnStart = showNavigationOverlayOnStart().get(),
        )
    }

    val paged: StateFlow<PagedSettings> = settings(
        scope,
        listOf(
            preferences.imageScaleType(),
            preferences.zoomStart(),
            preferences.cropBorders(),
            preferences.landscapeZoom(),
            preferences.navigateToPan(),
            preferences.navigationModePager(),
            preferences.navigationModeWebtoon(),
            preferences.pagerNavInverted(),
            preferences.webtoonNavInverted(),
        ),
    ) {
        val navigationMode = if (continuous) {
            ReaderPreferences.NavigationMode.fromValue(navigationModeWebtoon().get())
        } else {
            ReaderPreferences.NavigationMode.fromValue(navigationModePager().get())
        }
        PagedSettings(
            page = PagedSettings.Page(
                imageScaleType = ReaderPreferences.ScaleType.fromValue(imageScaleType().get()),
                zoomStart = ReaderPreferences.ZoomStartType.fromValue(zoomStart().get()),
                cropBorders = cropBorders().get(),
                landscapeZoom = landscapeZoom().get(),
            ),
            navigateToPan = navigateToPan().get(),
            navigation = NavigationSettings(
                mode = navigationMode,
                inverted = if (continuous) webtoonNavInverted().get() else pagerNavInverted().get(),
            ),
        )
    }

    val longStrip: StateFlow<LongStripSettings> = settings(
        scope,
        listOf(
            preferences.cropBordersWebtoon(),
            preferences.cropBordersContinuousVertical(),
            preferences.webtoonDisableZoomOut(),
        ),
    ) {
        LongStripSettings(
            cropBorders = if (continuousVertical) {
                cropBordersContinuousVertical().get()
            } else {
                cropBordersWebtoon().get()
            },
            zoomOutDisabled = webtoonDisableZoomOut().get(),
        )
    }

    val webgpuPaged: StateFlow<WebGpuPagedSettings> = settings(
        scope,
        webGpuSources() + listOf(
            preferences.dualPageSplitPaged(),
            preferences.dualPageInvertPaged(),
            preferences.dualPageRotateToFit(),
            preferences.dualPageRotateToFitInvert(),
            preferences.dualPageMatchHeights(),
            preferences.pageLayout(),
            preferences.transitionAnimation(),
            preferences.transitionAnimationDual(),
            preferences.cutoutMode(),
            preferences.cutoutModeDual(),
            preferences.cropInsteadOfZoom,
        ),
    ) {
        WebGpuPagedSettings(
            page = WebGpuPagedSettings.Page(
                dualPageView = when {
                    dualPageSplitPaged().get() || pageLayout().get() == PagerConfig.PageLayout.DOUBLE_PAGES -> {
                        ReaderPreferences.DualPageView.ALWAYS
                    }
                    pageLayout().get() == PagerConfig.PageLayout.AUTOMATIC -> ReaderPreferences.DualPageView.WIDE
                    else -> ReaderPreferences.DualPageView.NEVER
                },
                transitionAnimation = transitionAnimation().get(),
                transitionAnimationDual = transitionAnimationDual().get(),
                cutoutMode = cutoutMode().get(),
                cutoutModeDual = cutoutModeDual().get(),
                cropInsteadOfZoom = cropInsteadOfZoom.get(),
            ),
            common = commonSettings(isContinuous = false),
        )
    }

    val webgpuLongStrip: StateFlow<WebGpuLongStripSettings> = settings(
        scope,
        webGpuSources() + listOf(preferences.continuousMinWidth(), preferences.continuousGap()),
    ) {
        WebGpuLongStripSettings(
            page = WebGpuLongStripSettings.Page(
                continuousMinWidth = continuousMinWidth().get(),
                continuousGap = continuousGap().get(),
            ),
            common = commonSettings(isContinuous = true),
        )
    }

    private fun commonSettings(isContinuous: Boolean) = WebGpuSettings(
        doubleTapGesturesDisabled = preferences.disableDoubleTapGestures.get() || if (isContinuous) {
            !preferences.webtoonDoubleTapZoomEnabled().get()
        } else {
            !preferences.pagedDoubleTapZoomEnabled().get()
        },
        fastRenderingOnly = preferences.fastRenderingOnly.get() || preferences.webgpuFastRender().get(),
        holdUntilFinal = preferences.holdUntilFinal.get(),
        imageFilters = preferences.imageFilters.get(),
        tileFilters = preferences.tileFilters.get(),
        upscaler = preferences.upscaler.get().firstOrNull(),
        downscaler = preferences.downscaler.get().firstOrNull(),
    )

    private fun webGpuSources(): List<Preference<*>> = listOf(
        preferences.disableDoubleTapGestures,
        preferences.pagedDoubleTapZoomEnabled(),
        preferences.webtoonDoubleTapZoomEnabled(),
        preferences.fastRenderingOnly,
        preferences.webgpuFastRender(),
        preferences.holdUntilFinal,
        preferences.imageFilters,
        preferences.tileFilters,
        preferences.upscaler,
        preferences.downscaler,
    )

    private fun <T : Any> settings(
        scope: CoroutineScope,
        sources: List<Preference<*>>,
        read: ReaderPreferences.() -> T,
    ): StateFlow<T> {
        return sources.map { it.changes() }
            .merge()
            .map { preferences.read() }
            .stateIn(scope, SharingStarted.Eagerly, preferences.read())
    }
}
// KMK <--
