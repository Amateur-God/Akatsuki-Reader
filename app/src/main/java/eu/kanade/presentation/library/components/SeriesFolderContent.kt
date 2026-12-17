package eu.kanade.presentation.library.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import eu.kanade.core.preference.PreferenceMutableState
import eu.kanade.tachiyomi.ui.library.LibraryDisplayEntry
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mihon.app.di.globalAppGraph
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.util.LocalCensorEnabled
import tachiyomi.presentation.core.util.collectAsState
import kotlin.time.Duration.Companion.seconds

/** Drill-in view displaying the titles inside a single [LibraryDisplayEntry.SeriesFolder] in custom reading order. */
@Composable
fun SeriesFolderContent(
    folder: LibraryDisplayEntry.SeriesFolder,
    selection: Set<Long>,
    contentPadding: PaddingValues,
    getDisplayMode: () -> PreferenceMutableState<LibraryDisplayMode>,
    getColumnsForOrientation: (Boolean) -> PreferenceMutableState<Int>,
    onClickManga: (LibraryManga) -> Unit,
    onLongClickManga: (LibraryManga) -> Unit,
    onContinueReadingClicked: ((LibraryManga) -> Unit)?,
    onRefresh: () -> Boolean,
    onAddTitles: () -> Unit,
) {
    val censorEnabled by globalAppGraph.uiPreferences.censorLewdManga().collectAsState()
    val displayMode by getDisplayMode()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns by remember(isLandscape) { getColumnsForOrientation(isLandscape) }

    val entries = remember(folder.members) {
        folder.members.map { LibraryDisplayEntry.MangaItem(item = it) }
    }

    var isRefreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val topStartEndPadding = remember(contentPadding) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: androidx.compose.ui.unit.LayoutDirection) =
                contentPadding.calculateLeftPadding(layoutDirection)

            override fun calculateTopPadding() = contentPadding.calculateTopPadding()

            override fun calculateRightPadding(layoutDirection: androidx.compose.ui.unit.LayoutDirection) =
                contentPadding.calculateRightPadding(layoutDirection)

            override fun calculateBottomPadding() = 0.dp
        }
    }
    val innerPadding = remember(contentPadding) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: androidx.compose.ui.unit.LayoutDirection) = 0.dp

            override fun calculateTopPadding() = 0.dp

            override fun calculateRightPadding(layoutDirection: androidx.compose.ui.unit.LayoutDirection) = 0.dp

            override fun calculateBottomPadding() = contentPadding.calculateBottomPadding()
        }
    }

    CompositionLocalProvider(LocalCensorEnabled provides censorEnabled) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(topStartEndPadding),
        ) {
            if (entries.isEmpty()) {
                EmptyScreen(
                    stringRes = KMR.strings.series_empty,
                    modifier = Modifier.padding(innerPadding),
                    actions = persistentListOf(
                        EmptyScreenAction(
                            stringRes = KMR.strings.action_add_titles_to_series,
                            icon = Icons.Outlined.PlaylistAdd,
                            onClick = onAddTitles,
                        ),
                    ),
                )
            } else {
                PullRefresh(
                    refreshing = isRefreshing,
                    enabled = selection.isEmpty(),
                    onRefresh = {
                        val started = onRefresh()
                        if (!started) return@PullRefresh
                        scope.launch {
                            isRefreshing = true
                            delay(1.seconds)
                            isRefreshing = false
                        }
                    },
                ) {
                    when (displayMode) {
                        LibraryDisplayMode.List -> {
                            LibraryList(
                                items = entries,
                                contentPadding = innerPadding,
                                selection = selection,
                                onClick = onClickManga,
                                onLongClick = onLongClickManga,
                                onClickContinueReading = onContinueReadingClicked,
                                searchQuery = null,
                                onGlobalSearchClicked = {},
                            )
                        }

                        LibraryDisplayMode.CompactGrid, LibraryDisplayMode.CoverOnlyGrid -> {
                            LibraryCompactGrid(
                                items = entries,
                                showTitle = displayMode is LibraryDisplayMode.CompactGrid,
                                columns = columns,
                                contentPadding = innerPadding,
                                selection = selection,
                                onClick = onClickManga,
                                onLongClick = onLongClickManga,
                                onClickContinueReading = onContinueReadingClicked,
                                searchQuery = null,
                                onGlobalSearchClicked = {},
                            )
                        }

                        LibraryDisplayMode.ComfortableGrid -> {
                            LibraryComfortableGrid(
                                items = entries,
                                columns = columns,
                                contentPadding = innerPadding,
                                selection = selection,
                                onClick = onClickManga,
                                onLongClick = onLongClickManga,
                                onClickContinueReading = onContinueReadingClicked,
                                searchQuery = null,
                                onGlobalSearchClicked = {},
                            )
                        }

                        LibraryDisplayMode.ComfortableGridPanorama -> {
                            LibraryComfortableGrid(
                                items = entries,
                                columns = columns,
                                contentPadding = innerPadding,
                                selection = selection,
                                onClick = onClickManga,
                                onLongClick = onLongClickManga,
                                onClickContinueReading = onContinueReadingClicked,
                                searchQuery = null,
                                onGlobalSearchClicked = {},
                                usePanoramaCover = true,
                            )
                        }

                        LibraryDisplayMode.StaggeredGrid -> {
                            LibraryStaggeredGrid(
                                items = entries,
                                columns = columns,
                                contentPadding = innerPadding,
                                selection = selection,
                                onClick = onClickManga,
                                onLongClick = onLongClickManga,
                                searchQuery = null,
                                onGlobalSearchClicked = {},
                            )
                        }
                    }
                }
            }
        }
    }
}
