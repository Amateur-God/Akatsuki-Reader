package eu.kanade.tachiyomi.akatsuki.progress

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.akatsuki.progress.ReadingProgressRecovery.Candidate
import eu.kanade.tachiyomi.akatsuki.progress.ReadingProgressRecovery.Outcome
import kotlinx.coroutines.flow.update
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen

// AK -->
/** Lists library entries an older copy was read further than, and carries over the progress of the ticked ones. */
class ReadingProgressRecoveryScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val screenModel = rememberScreenModel { ReadingProgressRecoveryScreenModel() }
        val state by screenModel.state.collectAsState()

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    navigateUp = navigator::pop,
                    title = stringResource(KMR.strings.recover_progress_title),
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { paddingValues ->
            when {
                state.isLoading -> LoadingScreen(Modifier.padding(paddingValues))
                state.rows.isEmpty() -> EmptyScreen(
                    KMR.strings.recover_progress_none,
                    modifier = Modifier.padding(paddingValues),
                )
                else -> LazyColumn(
                    contentPadding = paddingValues,
                    modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                ) {
                    item {
                        Text(
                            text = stringResource(KMR.strings.recover_progress_summary),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    items(state.rows, key = { it.candidate.manga.id }) { row ->
                        CandidateRow(
                            row = row,
                            enabled = !state.isRecovering && row.outcome != Outcome.RECOVERED,
                            onToggle = { screenModel.toggle(row.candidate.manga.id) },
                        )
                    }
                    item {
                        val selected = state.rows.count { it.selected && it.outcome != Outcome.RECOVERED }
                        Button(
                            onClick = screenModel::recoverSelected,
                            enabled = !state.isRecovering && selected > 0,
                        ) {
                            Text(stringResource(KMR.strings.recover_progress_action, selected))
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun CandidateRow(row: ReadingProgressRecoveryScreenModel.Row, enabled: Boolean, onToggle: () -> Unit) {
        val candidate = row.candidate
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = row.selected, onCheckedChange = { onToggle() }, enabled = enabled)
            Column(modifier = Modifier.weight(1f)) {
                Text(text = candidate.manga.title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stringResource(
                        KMR.strings.recover_progress_old,
                        formatChapterNumber(candidate.oldReadTo),
                        candidate.oldSource,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = candidate.readTo
                        ?.let { stringResource(KMR.strings.recover_progress_current, formatChapterNumber(it)) }
                        ?: stringResource(KMR.strings.recover_progress_current_none),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = candidate.chapterCount
                        ?.let { stringResource(KMR.strings.recover_progress_count, it) }
                        ?: stringResource(KMR.strings.recover_progress_load_first),
                    style = MaterialTheme.typography.bodySmall,
                )
                when (row.outcome) {
                    Outcome.RECOVERED -> Text(
                        text = stringResource(KMR.strings.recover_progress_done),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Outcome.CHAPTERS_NOT_LOADED -> ErrorText(stringResource(KMR.strings.recover_progress_not_loaded))
                    Outcome.NOTHING_TO_MARK -> ErrorText(stringResource(KMR.strings.recover_progress_no_match))
                    Outcome.FAILED -> ErrorText(stringResource(KMR.strings.recover_progress_failed))
                    null -> Unit
                }
            }
            if (row.isRunning) CircularProgressIndicator(modifier = Modifier.padding(8.dp))
        }
    }

    @Composable
    private fun ErrorText(text: String) {
        Text(text = text, color = MaterialTheme.colorScheme.error)
    }
}

class ReadingProgressRecoveryScreenModel(
    private val recovery: ReadingProgressRecovery = ReadingProgressRecovery(),
) : StateScreenModel<ReadingProgressRecoveryScreenModel.State>(State()) {

    @Immutable
    data class Row(
        val candidate: Candidate,
        val selected: Boolean = false,
        val isRunning: Boolean = false,
        val outcome: Outcome? = null,
    )

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val isRecovering: Boolean = false,
        val rows: List<Row> = emptyList(),
    )

    init {
        screenModelScope.launchIO {
            val rows = recovery.find().map { Row(it) }
            mutableState.update { State(isLoading = false, rows = rows) }
        }
    }

    fun toggle(mangaId: Long) = updateRow(mangaId) { it.copy(selected = !it.selected) }

    fun recoverSelected() {
        if (state.value.isRecovering) return
        mutableState.update { it.copy(isRecovering = true) }
        screenModelScope.launchIO {
            state.value.rows
                .filter { it.selected && it.outcome != Outcome.RECOVERED }
                .forEach { row ->
                    val mangaId = row.candidate.manga.id
                    updateRow(mangaId) { it.copy(isRunning = true, outcome = null) }
                    val outcome = recovery.recover(row.candidate)
                    updateRow(mangaId) { it.copy(isRunning = false, outcome = outcome) }
                }
            mutableState.update { it.copy(isRecovering = false) }
        }
    }

    private fun updateRow(mangaId: Long, transform: (Row) -> Row) {
        mutableState.update { state ->
            state.copy(rows = state.rows.map { if (it.candidate.manga.id == mangaId) transform(it) else it })
        }
    }
}
// AK <--
