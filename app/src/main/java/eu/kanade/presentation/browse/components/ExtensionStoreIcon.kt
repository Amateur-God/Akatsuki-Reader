package eu.kanade.presentation.browse.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import coil3.compose.AsyncImage
import mihon.domain.extension.model.ExtensionStore

// KMK -->
@Composable
fun ExtensionStoreIcon(
    store: ExtensionStore,
    modifier: Modifier = Modifier,
    fallback: @Composable () -> Unit = {},
) {
    val iconUrl = store.iconUrl?.takeUnless { it.isBlank() }
    var failed by remember(iconUrl) { mutableStateOf(false) }
    if (iconUrl == null || failed) {
        fallback()
    } else {
        AsyncImage(
            model = iconUrl,
            contentDescription = null,
            onError = { failed = true },
            modifier = modifier,
        )
    }
}
// KMK <--
