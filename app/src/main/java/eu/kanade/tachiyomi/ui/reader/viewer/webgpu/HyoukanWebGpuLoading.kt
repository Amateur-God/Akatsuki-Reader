// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import ca.mpreg.webgpuviewer.viewer.ComposePageSize
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.reader.model.PredictedImageSize

/**
 * Black or white, whichever the page background can show. The loading chrome sits on the
 * reader's own background colour, chosen independently of the app theme, so the ambient
 * theme's content colour can be dark-on-dark.
 */
internal fun loadingChromeContentColor(background: Int): Int {
    val r = (background shr 16) and 0xff
    val g = (background shr 8) and 0xff
    val b = background and 0xff
    val luminance = (r * 299 + g * 587 + b * 114) / 1000
    return if (luminance >= 128) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
}

private val LoadingSpinEasing = Easing(::loadingSpinEase)

/** The fork's loading screen on Mihon's Compose page host: icon, percentage and current stage. */
@Composable
internal fun HyoukanLoadingScreen(progress: Float, stageText: String?) {
    val transition = rememberInfiniteTransition(label = "webgpu-loading")
    val turn by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(LOADING_SPIN_PERIOD_MS, easing = LoadingSpinEasing)),
        label = "webgpu-loading-turn",
    )
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Image(
            painter = painterResource(R.drawable.ic_houri),
            contentDescription = null,
            modifier = Modifier
                .size(112.dp)
                .graphicsLayer { rotationZ = turn * 360f },
            colorFilter = ColorFilter.tint(LocalContentColor.current),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "${loadingProgressPercent(progress)}%",
            style = MaterialTheme.typography.titleMedium,
        )
        stageText?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Predicted aspect only matters to a strip; paged progress remains viewport-sized. */
internal fun WebGpuViewer.loadingPageSize(predicted: PredictedImageSize?): ComposePageSize {
    if (!isContinuous) return ComposePageSize.Auto
    val footprint = predictedLoadingFootprint(predicted?.width ?: 0, predicted?.height ?: 0)
    return footprint?.let { ComposePageSize.Of(it.width, it.height) } ?: ComposePageSize.Auto
}

/** Publish header dimensions immediately, replacing only the Compose placeholder with its sized twin. */
internal fun WebGpuViewer.reserveFeatureImageSize(page: ViewerReaderPage, width: Int, height: Int) {
    val predicted = PredictedImageSize(width, height)
    if (!predicted.isValid) return
    page.page.predictedImageSize = predicted
    val viewer = this
    synchronized(lock) {
        if (!pageInCache(page)) return
        val previous = page.imagePage as? ProgressPage ?: return
        // Same chrome state, not a copy: the loader keeps writing to the page it started with.
        val replacement = ProgressPage(viewer, predicted, previous.chrome)
        page.imagePage = replacement
        cleanupImage(previous)
        viewerState.invalidate()
    }
}
// KMK <--
