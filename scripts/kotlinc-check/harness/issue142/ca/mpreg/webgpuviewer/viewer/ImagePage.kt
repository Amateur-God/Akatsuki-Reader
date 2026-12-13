package ca.mpreg.webgpuviewer.viewer

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

open class ImagePage

class ImageViewerContinuousState {
    var backgroundColor: Int = 0
    var entryAnimation: PageEntryAnimation = PageEntryAnimation.CONNECTED_TILE
    var entryDurationScale: Float = 1f
    var height: Int = 1000
    var pagesAbove: Int = 0
    var pagesBelow: Int = 0
    var onViewport: ((ImagePage?) -> Unit)? = null

    private var pageZero: ImagePage? = null

    fun setPageZero(page: ImagePage?) {
        pageZero = page
    }

    fun getPage(index: Int): ImagePage? = pageZero

    fun animateScroll(delta: Float) = Unit

    fun resetScroll() = Unit

    fun animateSlideIn(direction: Int) = Unit
}

@Composable
fun ImageViewerContinuous(modifier: Modifier, state: ImageViewerContinuousState) = Unit
