package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import ca.mpreg.webgpuviewer.viewer.ImagePage
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

open class WebGpuViewer(
    val activity: ReaderActivity,
    isReversed: Boolean,
    isVertical: Boolean,
    val viewerState: ImageViewerContinuousState,
) {
    open val isContinuous: Boolean = false
    open val preloadAhead: Int = 0
    open val preloadBehind: Int = 0
    open val cacheSize: Int = 10

    protected val scope = CoroutineScope(Dispatchers.Unconfined)
    internal val readerPreferences = ReaderPreferencesStub()
    private val viewersByImage = mutableMapOf<ImagePage, ViewerPage>()
    private val imagesByPage = mutableMapOf<ReaderPage, ImagePage>()

    var currentPage: ViewerPage? = null

    open inner class ViewerPage

    inner class ViewerReaderPage(val page: ReaderPage) : ViewerPage()

    protected fun viewerPageFor(imagePage: ImagePage): ViewerPage? = viewersByImage[imagePage]

    fun register(page: ReaderPage): ImagePage {
        val image = ImagePage()
        viewersByImage[image] = ViewerReaderPage(page)
        imagesByPage[page] = image
        return image
    }

    fun show(image: ImagePage) {
        currentPage = viewersByImage.getValue(image)
        (viewerState as ImageViewerContinuousState).setPageZero(image)
    }

    open fun destroy() = Unit

    open fun moveToPage(page: ReaderPage) {
        imagesByPage[page]?.let(::show)
        activity.onPageSelected(page, false)
    }

    protected open fun moveRight() = Unit

    protected open fun moveLeft() = Unit

    protected open fun animateTurn(direction: Int, fromSpread: ImagePage) = Unit

    @Composable
    open fun Content(modifier: Modifier) = Unit
}

internal class ReaderPreferencesStub {
    fun pageEntryAnimation() = StringPreferenceStub()
    fun pageEntryDuration() = IntPreferenceStub()
}

internal class StringPreferenceStub {
    fun get(): String = "CONNECTED_TILE"
    fun changes(): Flow<String> = flowOf("CONNECTED_TILE")
}

internal class IntPreferenceStub {
    fun get(): Int = 100
    fun changes(): Flow<Int> = flowOf(100)
}

class TransitionPage(
    val prevChapter: ReaderChapter?,
    val nextChapter: ReaderChapter?,
) : ImagePage()

internal fun WebGpuViewer.applyContinuousFeatureSettings() = Unit

internal fun WebGpuViewer.continuousPreloadAhead(): Int = 0

internal fun WebGpuViewer.continuousPreloadBehind(): Int = 0

internal fun WebGpuViewer.readerBackgroundColor(): Int = 0

internal fun WebGpuViewer.saveFeaturePosition(readerPage: ReaderPage? = null) = Unit

@Composable
internal fun WebGpuViewer.HyoukanPerfHud() = Unit
