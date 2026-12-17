package eu.kanade.presentation.more.settings.screen

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavKey
import coil3.compose.AsyncImage
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.theme.TachiyomiPreviewTheme
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.AniListAccount
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.anilist.AnilistApi
import eu.kanade.tachiyomi.data.track.anilist.dto.ALOAuth
import eu.kanade.tachiyomi.data.track.core.TrackerId
import eu.kanade.tachiyomi.util.system.openInBrowser
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import mihon.core.navigation.util.LocalBackStack
import mihon.core.viewmodel.StateViewModel
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.domain.track.repository.TrackRepository
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource

// INKUMI -->
@Serializable
data object AniListAccountsRoute : NavKey

@Composable
fun AniListAccountsScreen() {
    AniListAccountsScreenContent()
}

data class AniListAccountsScreenState(
    val accounts: List<AniListAccount> = emptyList(),
    val isLoading: Boolean = false,
    val isSyncing: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AniListAccountsScreenContent() {
    val backStack = LocalBackStack.current
    val context = LocalContext.current
    val screenModel = metroViewModel<AniListAccountsViewModel>()
    val state by screenModel.state.collectAsState()
    var pendingRemove by remember { mutableStateOf<AniListAccount?>(null) }

    val launchBrowserLogin = {
        context.openInBrowser(
            AnilistApi.authUrl().toString().toUri(),
            forceDefaultBrowser = true,
        )
    }

    pendingRemove?.let { account ->
        val wipeOnLogout = remember(account.id) { screenModel.deletesRecordsOnLogout() }
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = {
                Text(text = stringResource(KMR.strings.anilist_account_remove_title, account.displayName))
            },
            text = {
                Text(
                    text = stringResource(
                        if (wipeOnLogout) {
                            KMR.strings.anilist_account_remove_body_wipe
                        } else {
                            KMR.strings.anilist_account_remove_body
                        },
                        account.displayName,
                    ),
                )
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) {
                    Text(text = stringResource(MR.strings.action_cancel))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        screenModel.removeAccount(account.id, context)
                        pendingRemove = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(text = stringResource(MR.strings.logout))
                }
            },
        )
    }

    Scaffold(
        topBar = {
            AppBar(
                title = stringResource(KMR.strings.anilist_accounts),
                navigateUp = backStack::removeLastOrNull,
                actions = {
                    if (state.accounts.isNotEmpty()) {
                        IconButton(
                            enabled = !state.isSyncing,
                            onClick = { screenModel.refreshAllProfiles(context, showToast = true) },
                        ) {
                            Icon(
                                imageVector = Icons.Default.Sync,
                                contentDescription = stringResource(KMR.strings.anilist_refresh_profiles),
                            )
                        }
                    }
                    IconButton(onClick = launchBrowserLogin) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = stringResource(MR.strings.action_add),
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            when {
                state.isLoading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                state.accounts.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(text = stringResource(KMR.strings.no_accounts_found))
                        Button(onClick = launchBrowserLogin) {
                            Text(text = stringResource(MR.strings.login))
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(16.dp),
                    ) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = stringResource(KMR.strings.anilist_accounts_info),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                        items(state.accounts, key = { it.id }) { account ->
                            AniListAccountItem(
                                account = account,
                                onRemove = { pendingRemove = account },
                                onSetDefault = {
                                    screenModel.setDefaultAccount(account, context)
                                },
                                onRelogin = launchBrowserLogin,
                            )
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        screenModel.refreshAllProfiles(context, showToast = false)
    }
}

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class AniListAccountsViewModel(
    private val trackerManager: TrackerManager,
    private val trackPreferences: TrackPreferences,
    private val trackRepository: TrackRepository,
) : StateViewModel<AniListAccountsScreenState>(AniListAccountsScreenState()) {

    private val aniList = trackerManager.aniList

    init {
        viewModelScope.launch {
            aniList.accountsFlow.collect { accounts ->
                mutableState.update { it.copy(accounts = accounts, isLoading = false) }
            }
        }
        mutableState.update { it.copy(accounts = aniList.getAccounts(), isLoading = false) }
    }

    fun deletesRecordsOnLogout(): Boolean = trackPreferences.deleteTrackRecordsOnLogout().get()

    fun refreshAllProfiles(context: Context, showToast: Boolean) {
        viewModelScope.launchIO {
            mutableState.update { it.copy(isSyncing = true) }
            try {
                aniList.adoptLegacyTracksIfNeeded()
                val updated = aniList.refreshAllProfiles()
                if (showToast) {
                    withUIContext {
                        context.toast(context.stringResource(KMR.strings.anilist_profiles_refreshed, updated))
                    }
                }
            } finally {
                mutableState.update { it.copy(isSyncing = false) }
            }
        }
    }

    fun setDefaultAccount(account: AniListAccount, context: Context) {
        if (account.isDefault) return
        aniList.setDefaultAccount(account.id)
        context.toast(context.stringResource(KMR.strings.anilist_account_set_default, account.displayName))
    }

    fun removeAccount(accountId: String, context: Context) {
        viewModelScope.launchIO {
            aniList.logoutAccount(accountId)
            if (trackPreferences.deleteTrackRecordsOnLogout().get()) {
                try {
                    trackRepository.deleteAllByTrackerIdAndAccountId(TrackerId.ANILIST, accountId)
                } catch (e: Exception) {
                    withUIContext { context.toast(e.message.toString()) }
                }
            }
            withUIContext { context.toast(MR.strings.logout_success) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AniListAccountItem(
    account: AniListAccount,
    onRemove: () -> Unit,
    onSetDefault: () -> Unit,
    onRelogin: () -> Unit,
) {
    val borderColor = if (account.isDefault) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    Card(
        onClick = onSetDefault,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, borderColor),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = account.displayName.take(2).uppercase(),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    if (!account.avatarUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = account.avatarUrl,
                            contentDescription = null,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape),
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = account.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (account.isDefault) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ) {
                                Text(
                                    text = stringResource(KMR.strings.anilist_default_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        if (account.isExpired) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            ) {
                                Text(
                                    text = stringResource(KMR.strings.anilist_account_expired),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = "ID: ${account.id} · ${readableScoreFormat(account.scoreType)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                IconButton(onClick = onRemove) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = stringResource(MR.strings.action_delete),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }

            if (account.isExpired) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(KMR.strings.anilist_account_expired_message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                    )
                    Button(
                        onClick = onRelogin,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = stringResource(KMR.strings.anilist_relogin),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun readableScoreFormat(scoreType: String): String = when (scoreType) {
    Anilist.POINT_10_DECIMAL -> stringResource(KMR.strings.anilist_score_10_decimal)
    Anilist.POINT_100 -> stringResource(KMR.strings.anilist_score_100)
    Anilist.POINT_5 -> stringResource(KMR.strings.anilist_score_5)
    Anilist.POINT_3 -> stringResource(KMR.strings.anilist_score_3)
    else -> stringResource(KMR.strings.anilist_score_10)
}

@PreviewLightDark
@Composable
private fun AniListAccountItemPreview() {
    TachiyomiPreviewTheme {
        Surface {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AniListAccountItem(
                    account = AniListAccount(
                        userId = 612045,
                        username = "obito_main",
                        scoreType = Anilist.POINT_10_DECIMAL,
                        oauth = ALOAuth("token", "Bearer", 0L, 0L),
                        isDefault = true,
                    ),
                    onRemove = {},
                    onSetDefault = {},
                    onRelogin = {},
                )
                AniListAccountItem(
                    account = AniListAccount(
                        userId = 984310,
                        username = "obito_alt",
                        scoreType = Anilist.POINT_5,
                        oauth = ALOAuth("token", "Bearer", 0L, 0L),
                        isDefault = false,
                        isExpired = true,
                    ),
                    onRemove = {},
                    onSetDefault = {},
                    onRelogin = {},
                )
            }
        }
    }
}
// INKUMI <--
