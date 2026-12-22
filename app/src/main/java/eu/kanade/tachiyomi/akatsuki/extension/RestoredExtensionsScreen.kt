package eu.kanade.tachiyomi.akatsuki.extension

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.data.library.MetadataUpdateJob
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.extension.model.identityKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// AK -->
/**
 * Installs the extensions a restored backup's entries need ([PendingExtensionInstalls]): a list, all ticked, then one
 * install at a time through [ExtensionManager.installExtension]. With the default installer Android asks for each one;
 * the Private and Shizuku installers install them silently.
 */
class RestoredExtensionsScreen : Screen() {

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val screenModel = rememberScreenModel { RestoredExtensionsScreenModel(context.applicationContext) }
        val state by screenModel.state.collectAsState()

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    navigateUp = navigator::pop,
                    title = stringResource(KMR.strings.restored_extensions_title),
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { paddingValues ->
            when {
                state.isLoading -> LoadingScreen(Modifier.padding(paddingValues))
                state.rows.isEmpty() && state.unmatchedSources.isEmpty() -> EmptyScreen(
                    KMR.strings.restored_extensions_none,
                    modifier = Modifier.padding(paddingValues),
                )
                else -> LazyColumn(
                    contentPadding = paddingValues,
                    modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                ) {
                    item {
                        Text(
                            text = stringResource(KMR.strings.restored_extensions_summary),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    items(state.rows, key = { it.extension.identityKey }) { row ->
                        ExtensionRow(
                            row = row,
                            enabled = !state.isInstalling,
                            onToggle = { screenModel.toggle(row.extension.identityKey) },
                        )
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                            val selected = state.rows.count { it.selected && it.step != InstallStep.Installed }
                            Button(
                                onClick = screenModel::installSelected,
                                enabled = !state.isInstalling && selected > 0,
                            ) {
                                Text(stringResource(KMR.strings.restored_extensions_install, selected))
                            }
                            OutlinedButton(
                                onClick = {
                                    screenModel.dismiss()
                                    navigator.pop()
                                },
                                enabled = !state.isInstalling,
                            ) {
                                Text(stringResource(KMR.strings.restored_extensions_dismiss))
                            }
                        }
                    }
                    if (state.unmatchedSources.isNotEmpty()) {
                        item {
                            Text(
                                text = stringResource(KMR.strings.restored_extensions_unmatched),
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(top = MaterialTheme.padding.medium),
                            )
                        }
                        items(state.unmatchedSources) { source ->
                            Text(text = source, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ExtensionRow(row: RestoredExtensionsScreenModel.Row, enabled: Boolean, onToggle: () -> Unit) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled && row.step != InstallStep.Installed, onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = row.selected,
                onCheckedChange = { onToggle() },
                enabled = enabled && row.step != InstallStep.Installed,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = row.extension.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = row.extension.storeName + " · " +
                        stringResource(KMR.strings.restored_extensions_entries, row.extension.entryCount),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            when (row.step) {
                InstallStep.Pending, InstallStep.Downloading, InstallStep.Installing ->
                    CircularProgressIndicator(modifier = Modifier.padding(8.dp))
                InstallStep.Installed -> Text(stringResource(MR.strings.ext_installed))
                InstallStep.Error -> Text(
                    text = stringResource(KMR.strings.restored_extensions_failed),
                    color = MaterialTheme.colorScheme.error,
                )
                InstallStep.Idle, null -> Unit
            }
        }
    }
}

class RestoredExtensionsScreenModel(
    private val context: Context,
    private val extensionManager: ExtensionManager = Injekt.get(),
    private val store: PendingExtensionInstallsStore = PendingExtensionInstallsStore(context),
) : StateScreenModel<RestoredExtensionsScreenModel.State>(State()) {

    @Immutable
    data class Row(val extension: PendingExtension, val selected: Boolean = true, val step: InstallStep? = null)

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val isInstalling: Boolean = false,
        val rows: List<Row> = emptyList(),
        val unmatchedSources: List<String> = emptyList(),
        val fromOldApp: Boolean = false,
    )

    init {
        screenModelScope.launchIO {
            val pending = store.readNotInstalled(extensionManager)
            mutableState.update {
                State(
                    isLoading = false,
                    rows = pending.extensions.map { Row(it) },
                    unmatchedSources = pending.unmatchedSources,
                    fromOldApp = pending.fromOldApp,
                )
            }
        }
    }

    fun toggle(identityKey: String) {
        mutableState.update { state ->
            state.copy(
                rows = state.rows.map { if (it.extension.identityKey == identityKey) it.copy(selected = !it.selected) else it },
            )
        }
    }

    /** Installs the ticked extensions one at a time, so the system shows one prompt at a time. */
    fun installSelected() {
        if (state.value.isInstalling) return
        mutableState.update { it.copy(isInstalling = true) }
        screenModelScope.launchIO {
            try {
                installRows()
            } finally {
                // Also when the user leaves partway: covers for what is installed by then
                if (state.value.fromOldApp && state.value.rows.any { it.step == InstallStep.Installed }) {
                    MetadataUpdateJob.fetchMissingCovers(context)
                }
            }
            mutableState.update { it.copy(isInstalling = false) }
            // Done when every extension is in; the sources without one stay listed in the restore log
            if (state.value.rows.all { it.step == InstallStep.Installed }) store.clear()
        }
    }

    private suspend fun installRows() {
        if (extensionManager.availableExtensions.isEmpty()) extensionManager.findAvailableExtensions()
        val available = extensionManager.availableExtensions.associateBy { it.identityKey }
        state.value.rows
            .filter { it.selected && it.step != InstallStep.Installed }
            .forEach { row ->
                val extension = available[row.extension.identityKey]
                if (extension == null) {
                    setStep(row.extension.identityKey, InstallStep.Error)
                    return@forEach
                }
                var last: InstallStep = InstallStep.Pending
                setStep(row.extension.identityKey, last)
                try {
                    // The installer's flow does not end by itself: stop at the step that ends this install
                    extensionManager.installExtension(extension)
                        .transformWhile { step ->
                            emit(step)
                            !step.isCompleted()
                        }
                        .collect { step ->
                            last = step
                            setStep(row.extension.identityKey, step)
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    last = InstallStep.Error
                }
                setStep(row.extension.identityKey, if (last == InstallStep.Installed) last else InstallStep.Error)
            }
    }

    fun dismiss() {
        store.clear()
    }

    private fun setStep(identityKey: String, step: InstallStep) {
        mutableState.update { state ->
            state.copy(rows = state.rows.map { if (it.extension.identityKey == identityKey) it.copy(step = step) else it })
        }
    }
}
// AK <--
