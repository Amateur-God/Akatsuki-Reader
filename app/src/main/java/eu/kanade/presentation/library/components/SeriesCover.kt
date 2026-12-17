package eu.kanade.presentation.library.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.tachiyomi.ui.library.SeriesFolderPolicy
import tachiyomi.presentation.core.util.LocalCensorEnabled
import java.io.File
import tachiyomi.domain.manga.model.MangaCover as MangaCoverModel

/**
 * Renders a series folder's cover using gallery custom image, picked member cover, or
 * a responsive collage of the first member titles.
 */
@Composable
fun SeriesFolderCover(
    coverChoice: SeriesFolderPolicy.CoverChoice,
    coverManga: MangaCoverModel?,
    previewCovers: List<Pair<MangaCoverModel, Boolean>>,
    modifier: Modifier = Modifier,
    coverVariant: MangaCover = MangaCover.Book,
    alpha: Float = 1f,
    isSelected: Boolean = false,
    shouldCensor: Boolean = false,
    shape: Shape = MaterialTheme.shapes.extraSmall,
    bgColor: Color? = null,
    size: MangaCover.Size = MangaCover.Size.Normal,
) {
    val resolvedBg = bgColor ?: MaterialTheme.colorScheme.surface.takeIf { isSelected }
    val blurModifier = if (shouldCensor) Modifier.blur(16.dp) else Modifier

    when (coverChoice) {
        is SeriesFolderPolicy.CoverChoice.CustomFile -> {
            val context = LocalContext.current
            val request = remember(coverChoice.seriesId, coverChoice.path, coverChoice.updatedAt) {
                ImageRequest.Builder(context)
                    .data(File(coverChoice.path))
                    .memoryCacheKey("series_cover_${coverChoice.seriesId}_${coverChoice.updatedAt}")
                    .diskCacheKey("series_cover_${coverChoice.seriesId}_${coverChoice.updatedAt}")
                    .crossfade(true)
                    .build()
            }
            coverVariant(
                data = request,
                modifier = modifier.then(blurModifier),
                shape = shape,
                alpha = alpha,
                bgColor = resolvedBg,
                size = size,
            )
        }

        is SeriesFolderPolicy.CoverChoice.CustomUrl -> {
            val context = LocalContext.current
            val request = remember(coverChoice.seriesId, coverChoice.url, coverChoice.updatedAt) {
                ImageRequest.Builder(context)
                    .data(coverChoice.url)
                    .memoryCacheKey(
                        "series_cover_url_${coverChoice.seriesId}_${coverChoice.updatedAt}_${coverChoice.url.hashCode()}",
                    )
                    .diskCacheKey("series_cover_url_${coverChoice.seriesId}_${coverChoice.url.hashCode()}")
                    .crossfade(true)
                    .build()
            }
            coverVariant(
                data = request,
                modifier = modifier.then(blurModifier),
                shape = shape,
                alpha = alpha,
                bgColor = resolvedBg,
                size = size,
            )
        }

        is SeriesFolderPolicy.CoverChoice.MemberManga -> {
            if (coverManga != null) {
                coverVariant(
                    data = coverManga,
                    modifier = modifier.then(blurModifier),
                    shape = shape,
                    alpha = alpha,
                    bgColor = resolvedBg,
                    size = size,
                )
            } else {
                SeriesCollageCover(
                    previewCovers = previewCovers,
                    modifier = modifier,
                    ratio = coverVariant.ratio,
                    alpha = alpha,
                    shape = shape,
                    bgColor = resolvedBg,
                )
            }
        }

        is SeriesFolderPolicy.CoverChoice.Collage -> {
            SeriesCollageCover(
                previewCovers = previewCovers,
                modifier = modifier,
                ratio = coverVariant.ratio,
                alpha = alpha,
                shape = shape,
                bgColor = resolvedBg,
            )
        }
    }
}

@Composable
private fun SeriesCollageCover(
    previewCovers: List<Pair<MangaCoverModel, Boolean>>,
    modifier: Modifier = Modifier,
    ratio: Float = MangaCover.Book.ratio,
    alpha: Float = 1f,
    shape: Shape = MaterialTheme.shapes.extraSmall,
    bgColor: Color? = null,
) {
    val censorEnabled = LocalCensorEnabled.current
    val tiles = previewCovers.take(4)
    val gap = 1.5.dp

    Box(
        modifier = modifier
            .aspectRatio(ratio)
            .clip(shape)
            .background(bgColor ?: MaterialTheme.colorScheme.surfaceContainerHigh)
            .alpha(alpha),
        contentAlignment = Alignment.Center,
    ) {
        when (tiles.size) {
            0 -> {
                Icon(
                    imageVector = Icons.Outlined.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(32.dp),
                )
            }

            1 -> {
                CollageTile(
                    cover = tiles[0].first,
                    shouldCensor = censorEnabled && tiles[0].second,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            2 -> {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    tiles.forEach { (cover, isLewd) ->
                        CollageTile(
                            cover = cover,
                            shouldCensor = censorEnabled && isLewd,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
            }

            else -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        CollageTileSlot(tiles.getOrNull(0), censorEnabled, Modifier.weight(1f).fillMaxHeight())
                        CollageTileSlot(tiles.getOrNull(1), censorEnabled, Modifier.weight(1f).fillMaxHeight())
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        CollageTileSlot(tiles.getOrNull(2), censorEnabled, Modifier.weight(1f).fillMaxHeight())
                        CollageTileSlot(tiles.getOrNull(3), censorEnabled, Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
        }
    }
}

@Composable
private fun CollageTileSlot(
    entry: Pair<MangaCoverModel, Boolean>?,
    censorEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    if (entry != null) {
        CollageTile(
            cover = entry.first,
            shouldCensor = censorEnabled && entry.second,
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun CollageTile(
    cover: MangaCoverModel,
    shouldCensor: Boolean,
    modifier: Modifier = Modifier,
) {
    AsyncImage(
        model = cover,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.then(if (shouldCensor) Modifier.blur(16.dp) else Modifier),
    )
}
