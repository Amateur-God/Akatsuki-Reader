// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import ca.mpreg.webgpuviewer.renderer.WebGpuRenderer
import ca.mpreg.webgpuviewer.viewer.RenderProbe
import eu.kanade.tachiyomi.util.system.isDebugBuildType
import kotlinx.coroutines.delay

/** Small, debug-only surface for the same live facts exported in the session report. */
@Composable
internal fun WebGpuViewer.HyoukanPerfHud(modifier: Modifier = Modifier) {
    val enabled by readerPreferences.webgpuPerfHud().changes().collectAsState(
        initial = readerPreferences.webgpuPerfHud().get(),
    )
    if (!enabled || !isDebugBuildType) return
    var text by remember { mutableStateOf("") }
    LaunchedEffect(this) {
        while (true) {
            text = buildString {
                append("${WebGpuRenderer.lastFrameTimeMs.fmt()}ms / ${WebGpuRenderer.recentAvgFrameTimeMs.fmt()}ms avg")
                append("  ${WebGpuRenderer.estimatedFps.fmt()}fps\n")
                append("gen=${WebGpuRenderer.deviceGeneration} frames=${viewerState.renderer.presentedFrames} ")
                append("parks=${viewerState.renderer.surfaceParkCount}\n")
                append("${memoryBudget.deviceTier} ${memoryBudget.budget().pressure}\n")
                append(RenderProbe.summary())
            }
            delay(500)
        }
    }
    Text(
        text = text,
        color = Color.White,
        fontFamily = FontFamily.Monospace,
        fontSize = 10.sp,
        lineHeight = 12.sp,
        modifier = modifier
            .zIndex(1f)
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(4.dp),
    )
}

private fun Float.fmt(): String = "%.1f".format(this)
// KMK <--
