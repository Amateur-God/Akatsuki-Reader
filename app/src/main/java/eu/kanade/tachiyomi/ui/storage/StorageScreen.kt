package eu.kanade.tachiyomi.ui.storage

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.more.storage.StorageScreenContent
import kotlinx.serialization.Serializable
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.util.LocalBackStack
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource

// KMK -->
@Serializable
data object StorageOverviewRoute : NavKey

@Composable
fun StorageScreen() {
    val backStack = LocalBackStack.current
    val viewModel = metroViewModel<StorageViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(KMR.strings.storage_overview),
                navigateUp = backStack::removeLastOrNull,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { paddingValues ->
        when (val current = state) {
            is StorageViewModel.State.Loading -> {
                Column(modifier = Modifier.padding(paddingValues).padding(24.dp)) {
                    Text(
                        text = stringResource(KMR.strings.storage_overview_calculating, "${current.progress}%"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LinearProgressIndicator(
                        progress = { current.progress / 100f },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                }
            }
            is StorageViewModel.State.Success -> StorageScreenContent(
                state = current,
                paddingValues = paddingValues,
                onCategorySelected = viewModel::selectCategory,
                onDelete = viewModel::delete,
                onClickCover = { backStack.add(MangaRoute(it.entry.manga.id)) },
            )
        }
    }
}
// KMK <--
