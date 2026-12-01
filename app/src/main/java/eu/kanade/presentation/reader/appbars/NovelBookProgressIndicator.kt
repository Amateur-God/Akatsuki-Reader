// KMK -->
package eu.kanade.presentation.reader.appbars

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelTypography
import eu.kanade.tachiyomi.ui.reader.viewer.novel.toColorIntOrNull

/** Content height; the status-line overlay uses the same offset when both are at the top. */
internal val novelBookProgressHeight = 28.dp

/**
 * Read-only progress through the whole open EPUB, kept outside the animated reader controls.
 *
 * No pointer handlers belong here: seeking remains the bottom navigator's job, and the book's tap
 * zones must behave exactly as they do without the indicator.
 */
@Composable
internal fun NovelBookProgressIndicator(
    progressPercent: Int,
    backgroundHex: String?,
    modifier: Modifier = Modifier,
) {
    val percent = progressPercent.coerceIn(0, 100)
    val backgroundColor = backgroundHex?.toColorIntOrNull()?.let(::Color) ?: MaterialTheme.colorScheme.surface
    val contentColor = backgroundHex
        ?.let(NovelTypography::contrastingForeground)
        ?.toColorIntOrNull()
        ?.let(::Color)
        ?: MaterialTheme.colorScheme.onSurface

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(backgroundColor)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(novelBookProgressHeight)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LinearProgressIndicator(
                progress = { percent / 100f },
                modifier = Modifier
                    .weight(1f)
                    .height(3.dp),
                color = contentColor,
                trackColor = contentColor.copy(alpha = 0.24f),
            )
            Text(
                text = "$percent%",
                color = contentColor,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
        }
    }
}
// KMK <--
