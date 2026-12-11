// KMK --> Preserve reviewed hook islands around imports; keep their contents manually sorted.
@file:Suppress("ktlint:standard:import-ordering")
// KMK <--

package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
// KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
import androidx.compose.runtime.mutableStateOf
// KMK <--
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
// KMK --> First-viewport loading geometry.
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
// KMK <--
import ca.mpreg.webgpuviewer.viewer.ComposePageSize
import ca.mpreg.webgpuviewer.viewer.ImagePage
// KMK --> Live content-column width for loading geometry.
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
// KMK <--
import eu.kanade.presentation.reader.ChapterTransition
import eu.kanade.presentation.reader.ReaderError
import eu.kanade.presentation.util.formattedMessage
import eu.kanade.tachiyomi.ui.reader.model.ChapterTransition
// KMK --> Header/split geometry for the custom loading page.
import eu.kanade.tachiyomi.ui.reader.model.PredictedImageSize
// KMK <--
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderThemedContent
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.source.local.isLocal

/** The side padding `PagerTransitionHolder` gave the same transition view. */
private const val TRANSITION_SIDE_PADDING = 64

/** The padding `WebtoonTransitionHolder` gave it, which took only the height it needed. */
private const val STRIP_TRANSITION_SIDE_PADDING = 32
private const val STRIP_TRANSITION_VERTICAL_PADDING = 128

/** How much of the viewport `WebtoonPageHolder` gave its error layout. */
private const val STRIP_ERROR_HEIGHT_FRACTION = 0.8f

/** The top margin `WebtoonPageHolder` gave its spinner, as a fraction of the viewport. */
private const val STRIP_PROGRESS_TOP_FRACTION = 0.25f

/**
 * The reader's own chapter and page chrome, as composables, in the reader's theme.
 *
 * Built on the reader background, which is fixed for the page's life: a theme change rebuilds every
 * page (see [WebGpuViewer]'s image property listener).
 */
abstract class ReaderComposePage(
    protected val viewer: WebGpuViewer,
    size: ComposePageSize = ComposePageSize.Auto,
) : ImagePage.Compose(size, viewer.readerBackgroundColor()) {

    /**
     * The theme goes on here because the library's page knows nothing of the app's colours.
     */
    @Composable
    final override fun BoxScope.Content() {
        ReaderThemedContent(viewer.readerThemedContext) { PageContent() }
    }

    @Composable
    protected abstract fun PageContent()
}

/**
 * A page that failed to load or decode, with the pager's error layout: the message, Retry, and
 * Open in WebView for an image that came off the web.
 */
class ErrorPage internal constructor(
    viewer: WebGpuViewer,
    private val viewerPage: WebGpuViewer.ViewerReaderPage?,
    private val error: Throwable?,
) : ReaderComposePage(
    viewer,
    // WebtoonPageHolder gave its error layout less than a screen, so the page below shows through.
    if (viewer is WebGpuViewerContinuous) ComposePageSize.Wrap else ComposePageSize.Auto,
) {

    @Composable
    override fun PageContent() {
        val context = LocalContext.current
        // As the pager's own error layout: only offered for an image that came off the web.
        val imageUrl = viewerPage?.page?.imageUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
        val strip = if (viewer is WebGpuViewerContinuous) {
            Modifier.fillMaxHeight(STRIP_ERROR_HEIGHT_FRACTION).wrapContentHeight()
        } else {
            Modifier
        }

        ReaderError(
            modifier = strip,
            message = with(context) { error?.formattedMessage },
            onRetry = { viewerPage?.let { viewer.retryLoad(it) } },
            onOpenInWebView = imageUrl?.let {
                {
                    val sourceId = viewer.activity.viewModel.manga?.source
                    context.startActivity(WebViewActivity.newIntent(context, it, sourceId))
                }
            },
        )
    }
}

// KMK --> The fork's custom loading screen and predicted aspect on Mihon's Compose host.
/**
 * Progress and stage for one page's loading chrome.
 *
 * They live in this holder rather than on [ProgressPage] because a page's shell can be replaced
 * while it loads (header validation swaps in a sized twin); the loader keeps writing to the
 * original, so a copy on the replacement would freeze the visible percentage and stage.
 */
class LoadingChromeState {
    var progress by mutableFloatStateOf(0f)
    var stageText by mutableStateOf<String?>(null)
}

class ProgressPage(
    viewer: WebGpuViewer,
    predicted: PredictedImageSize? = null,
    internal val chrome: LoadingChromeState = LoadingChromeState(),
) : ReaderComposePage(viewer, viewer.loadingPageSize(predicted)) {
// KMK <--
    init {
        isPlaceholder = true
    }

    // KMK --> Continuous loaders stay live; no full-page animated texture captures.
    override val usesLiveWindow: Boolean get() = viewer is WebGpuViewerContinuous
    // KMK <--

    /**
     * 0 to 1. On the page, not in the composition, which is dropped when the page goes out of
     * reach. Written from the loader's collector; snapshot state takes writes from any thread.
     */
    var progress: Float
        get() = chrome.progress
        set(value) {
            chrome.progress = value.fastCoerceIn(0f, 1f)
        }

    // KMK --> The decode pipeline's human-readable stage, independent of download percentage.
    var stageText: String?
        get() = chrome.stageText
        set(value) {
            chrome.stageText = value
        }
    // KMK <--

    @Composable
    private fun ProgressContent() {
        // The page background is the reader's, chosen independently of the app theme; deriving
        // the chrome colour from it keeps the icon, percentage and stage legible in both.
        CompositionLocalProvider(
            LocalContentColor provides Color(loadingChromeContentColor(viewer.readerBackgroundColor())),
        ) {
            HyoukanLoadingScreen(progress, stageText)
        }
    }
    // KMK <--

    @Composable
    override fun PageContent() {
        if (viewer !is WebGpuViewerContinuous) {
            // KMK --> Reviewed Hyoukan compatibility hook; see FEATURE_LEDGER.md.
            ProgressContent()
            // KMK <--
            return
        }
        // KMK --> Keep loading chrome in the first viewport, cancelling the page's width-fit scale.
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val configuration = LocalConfiguration.current
            val continuousState = viewer.viewerState as ImageViewerContinuousState
            val layout = continuousLoadingLayout(
                pageWidth = maxWidth.value,
                pageHeight = maxHeight.value,
                viewportWidth = continuousLoadingViewportWidth(
                    screenWidth = configuration.screenWidthDp.toFloat(),
                    surfaceWidth = continuousState.width,
                    columnWidth = continuousState.forceColumnWidth,
                ),
                viewportHeight = configuration.screenHeightDp.toFloat(),
            )
            // An unmeasured page has no first viewport yet; the chrome still needs a frame, or the
            // icon, percentage and stage are clipped to nothing while the page loads.
            val chromeHeight = loadingChromeHeight(layout, configuration.screenHeightDp.toFloat())
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(chromeHeight.dp)
                    .padding(top = chromeHeight.dp * STRIP_PROGRESS_TOP_FRACTION),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        // Measure the real chrome, then shrink only its drawing into this capture.
                        .wrapContentSize(unbounded = true)
                        .graphicsLayer {
                            scaleX = layout.contentScale
                            scaleY = layout.contentScale
                        },
                ) {
                    ProgressContent()
                }
            }
        }
        // KMK <--
    }
}

/** The page between two chapters, or before the first and after the last. */
class TransitionPage(
    viewer: WebGpuViewer,
    val prevChapter: ReaderChapter?,
    val nextChapter: ReaderChapter?,
) : ReaderComposePage(viewer, ComposePageSize.Wrap) {

    /** As the pager and webtoon adapters framed it: leaving [prevChapter] for [nextChapter]. */
    private val transition: ChapterTransition? = when {
        prevChapter != null -> ChapterTransition.Next(prevChapter, nextChapter)
        nextChapter != null -> ChapterTransition.Prev(nextChapter, null)
        else -> null
    }

    @Composable
    override fun PageContent() {
        val transition = transition ?: return
        val goingToChapterDownloaded by produceState(false, transition) {
            value = withContext(Dispatchers.IO) { isDownloaded(transition) }
        }

        CompositionLocalProvider(
            LocalTextStyle provides MaterialTheme.typography.bodySmall,
            LocalContentColor provides MaterialTheme.colorScheme.onBackground,
        ) {
            // The padding the holder each viewer used to inflate this into gave it.
            val padding = if (viewer is WebGpuViewerContinuous) {
                Modifier.padding(
                    horizontal = STRIP_TRANSITION_SIDE_PADDING.dp,
                    vertical = STRIP_TRANSITION_VERTICAL_PADDING.dp,
                )
            } else {
                Modifier.padding(horizontal = TRANSITION_SIDE_PADDING.dp)
            }
            Box(modifier = padding.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                ChapterTransition(
                    transition = transition,
                    currChapterDownloaded = transition.from.pageLoader?.isLocal == true,
                    goingToChapterDownloaded = goingToChapterDownloaded,
                )
            }
        }
    }

    /** `ReaderTransitionView.bind`'s answer, which reads the disk. */
    private suspend fun isDownloaded(transition: ChapterTransition): Boolean {
        val manga = viewer.activity.viewModel.manga ?: return false
        if (manga.isLocal()) return true
        val chapter = transition.to?.chapter ?: return false
        // KMK --> The fork exposes its resolved HTTP source through getSource().
        val source = viewer.activity.viewModel.getSource() ?: return false
        // KMK <--
        return viewer.downloadManager.isChapterDownloadedOnDisk(
            chapterName = chapter.name,
            chapterScanlator = chapter.scanlator,
            chapterUrl = chapter.url,
            mangaTitle = manga.title,
            source = source,
        )
    }
}
