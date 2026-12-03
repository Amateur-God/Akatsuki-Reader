// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import ca.mpreg.webgpuviewer.viewer.ImagePage
import mtl.MtlController
import java.util.WeakHashMap

/**
 * Feature-owned state that must not become fields in Mihon's viewer/page classes.
 * Weak keys follow the upstream cache's lifetime; translated images are still released explicitly.
 */
internal object HyoukanWebGpuRuntime {
    internal class TranslationState(val owner: WebGpuViewer) {
        @Volatile var generation: Int = 0

        @Volatile var original: ImagePage? = null

        @Volatile var translated: ImagePage.ImageSingle? = null
    }

    private val managers = WeakHashMap<WebGpuViewer, MtlController>()
    private val translations = WeakHashMap<ViewerReaderPage, TranslationState>()

    @Synchronized
    fun setTranslationManager(viewer: WebGpuViewer, manager: MtlController?) {
        if (manager == null) managers.remove(viewer) else managers[viewer] = manager
    }

    @Synchronized
    fun translationManager(viewer: WebGpuViewer): MtlController? = managers[viewer]

    @Synchronized
    fun translationState(page: ViewerReaderPage, owner: WebGpuViewer): TranslationState =
        translations.getOrPut(page) { TranslationState(owner) }

    @Synchronized
    fun translationStateOrNull(page: ViewerReaderPage): TranslationState? = translations[page]

    @Synchronized
    fun translationPages(owner: WebGpuViewer): List<ViewerReaderPage> =
        translations.filterValues { it.owner === owner }.keys.toList()

    @Synchronized
    fun removeTranslation(page: ViewerReaderPage): TranslationState? = translations.remove(page)

    @Synchronized
    fun removeViewerTranslations(owner: WebGpuViewer): List<TranslationState> {
        val pages = translationPages(owner)
        return pages.mapNotNull { translations.remove(it) }.also { managers.remove(owner) }
    }

    /** Returns translated images that became unowned because upstream cleaned their source page. */
    @Synchronized
    fun onImageCleanup(owner: WebGpuViewer, image: ImagePage): List<ImagePage> {
        val orphaned = mutableListOf<ImagePage>()
        val iterator = translations.entries.iterator()
        while (iterator.hasNext()) {
            val state = iterator.next().value
            if (state.owner !== owner) continue
            if (state.translated === image) {
                state.translated = null
                state.generation++
            }
            if (state.original === image) {
                state.translated?.let(orphaned::add)
                iterator.remove()
            }
        }
        return orphaned
    }
}
// KMK <--
