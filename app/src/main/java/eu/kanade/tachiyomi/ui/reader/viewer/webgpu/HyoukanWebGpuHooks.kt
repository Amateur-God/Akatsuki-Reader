// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import ca.mpreg.webgpuviewer.viewer.ImagePage
import mihon.app.di.appGraph

internal fun WebGpuViewer.installFeatureExtensions() {
    installBuiltinWebGpuExtensions()
    HyoukanWebGpuRuntime.setTranslationManager(this, activity.appGraph.mtlController)
}

internal fun WebGpuViewer.featurePageContext(page: ViewerReaderPage) = WebGpuPageRef(
    chapterId = page.page.chapter.chapter.id ?: -1L,
    pageIndex = page.page.index,
    mangaId = page.page.chapter.chapter.manga_id ?: -1L,
)

internal suspend fun WebGpuViewer.transformFeatureBytes(
    page: ViewerReaderPage,
    sourceBytes: ByteArray,
): ByteArray = applyByteTransforms(WebGpuExtensions.active(), featurePageContext(page), sourceBytes)

internal suspend fun WebGpuViewer.bypassStreamingForFeatures(page: ViewerReaderPage): Boolean =
    requiresWholeFile(WebGpuExtensions.active(), featurePageContext(page))

internal fun WebGpuViewer.displayFeaturePage(page: ViewerReaderPage, original: ImagePage): ImagePage =
    displayTranslationPage(page, original)

internal fun WebGpuViewer.onFeatureImageCleanup(image: ImagePage) {
    onTranslationImageCleanup(image)
}

internal fun WebGpuViewer.onFeatureViewerDestroyed() {
    closeFeatureDiagnostics()
    destroyFeatureDecodeObservability()
    destroyFeaturePageRefetch()
    destroyFeatureScheduling()
    destroyHyoukanPresentation()
    destroyHyoukanMemory()
    destroyFeatureRestore()
    onTranslationViewerDestroyed()
    HyoukanWebGpuRuntime.setTranslationManager(this, null)
}
// KMK <--
