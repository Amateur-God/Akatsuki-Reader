package eu.kanade.presentation.more.settings.screen.appearance

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.NavBarStyle
import eu.kanade.domain.ui.model.NavLabelMode
import eu.kanade.domain.ui.model.NavTabId
import eu.kanade.domain.ui.model.NavTabPolicy
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.icon
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.serialization.Serializable
import mihon.app.di.globalAppGraph
import mihon.core.navigation.util.LocalBackStack
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.FloatingNavigationBar
import tachiyomi.presentation.core.components.material.FloatingNavigationBarItem
import tachiyomi.presentation.core.components.material.NavigationBar
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.util.plus

@Serializable
data object SettingsNavbarTabsRoute : NavKey

@Composable
fun SettingsNavbarTabsScreen() {
    val backStack = LocalBackStack.current
    val context = LocalContext.current
    val uiPreferences: UiPreferences = remember { globalAppGraph.uiPreferences }

    remember(uiPreferences) {
        uiPreferences.ensureNavBarMigrated()
    }

    val orderedTabs by uiPreferences.navTabOrderFlow().collectAsState(initial = uiPreferences.getOrderedNavTabs())
    val hiddenTabs by uiPreferences.hiddenNavTabsFlow().collectAsState(initial = uiPreferences.getHiddenNavTabs())
    val navBarStyle by uiPreferences.navBarStyle().collectAsState()
    val labelMode by uiPreferences.navBarLabelMode().collectAsState()
    val startTab by uiPreferences.navBarStartTab().collectAsState()

    val tabOrderState = remember { orderedTabs.toMutableStateList() }
    var pendingDrop by remember { mutableStateOf(false) }

    val resetTabsAction: () -> Unit = {
        uiPreferences.resetNavTabsCustomization()
        pendingDrop = false
        tabOrderState.clear()
        tabOrderState.addAll(NavTabId.defaultOrder)
        context.toast(KMR.strings.pref_navbar_reset_done)
    }

    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(KMR.strings.pref_navbar_customize_tabs),
                navigateUp = { backStack.removeLastOrNull() },
                actions = {
                    IconButton(onClick = resetTabsAction) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(KMR.strings.pref_navbar_reset_tabs),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { contentPadding ->
        val lazyListState = rememberLazyListState()
        val listPadding = contentPadding + PaddingValues(horizontal = MaterialTheme.padding.medium)
        val reorderableState = rememberReorderableLazyListState(lazyListState, listPadding) { from, to ->
            val fromIndex = tabOrderState.indexOfFirst { it.storageKey == from.key }
            val toIndex = tabOrderState.indexOfFirst { it.storageKey == to.key }
            if (fromIndex == -1 || toIndex == -1 || fromIndex == toIndex) return@rememberReorderableLazyListState
            val moved = tabOrderState.removeAt(fromIndex)
            tabOrderState.add(toIndex, moved)
            pendingDrop = true
        }

        LaunchedEffect(reorderableState.isAnyItemDragging) {
            if (!reorderableState.isAnyItemDragging && pendingDrop) {
                pendingDrop = false
                uiPreferences.setNavTabOrder(tabOrderState.toList())
            }
        }

        LaunchedEffect(orderedTabs) {
            if (!reorderableState.isAnyItemDragging) {
                tabOrderState.clear()
                tabOrderState.addAll(orderedTabs)
            }
        }

        val liveVisibleTabs = remember(tabOrderState.toList(), hiddenTabs) {
            NavTabPolicy.visibleTabs(tabOrderState, hiddenTabs)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = lazyListState,
            contentPadding = listPadding,
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            item(key = "navbar-preview") {
                NavbarLivePreviewCard(
                    visibleTabs = liveVisibleTabs,
                    navBarStyle = navBarStyle,
                    labelMode = labelMode,
                    startTab = startTab,
                )
            }

            item(key = "navbar-hint") {
                Text(
                    text = stringResource(KMR.strings.pref_navbar_customize_tabs_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(
                        top = MaterialTheme.padding.extraSmall,
                        bottom = MaterialTheme.padding.extraSmall,
                    ),
                )
            }

            items(
                items = tabOrderState,
                key = { it.storageKey },
            ) { tab ->
                val isVisible = tab !in hiddenTabs
                val toggleEnabled = if (tab.lockedVisible) {
                    false
                } else {
                    NavTabPolicy.canSetVisible(tab, visible = !isVisible, currentHidden = hiddenTabs)
                }

                ReorderableItem(reorderableState, tab.storageKey) {
                    NavbarTabEditorRow(
                        modifier = Modifier.animateItem(),
                        tab = tab,
                        isVisible = isVisible,
                        toggleEnabled = toggleEnabled,
                        isStartupTab = startTab == tab,
                        onToggleVisible = { nextVisible ->
                            if (uiPreferences.setNavTabVisible(tab, nextVisible) && !nextVisible && startTab == tab) {
                                val nextStart = NavTabPolicy.resolveStartTab(startTab, uiPreferences.getVisibleNavTabs())
                                uiPreferences.navBarStartTab().set(nextStart)
                            }
                        },
                    )
                }
            }

            item(key = "navbar-bottom-spacer") {
                Spacer(modifier = Modifier.height(MaterialTheme.padding.medium))
            }
        }
    }
}

@Composable
private fun NavbarLivePreviewCard(
    visibleTabs: List<NavTabId>,
    navBarStyle: NavBarStyle,
    labelMode: NavLabelMode,
    startTab: NavTabId,
) {
    var selectedTab by remember(startTab) { mutableStateOf(startTab) }
    val resolvedSelected = if (selectedTab in visibleTabs) selectedTab else visibleTabs.first()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = MaterialTheme.padding.small),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
    ) {
        Text(
            text = stringResource(KMR.strings.pref_navbar_preview),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                if (navBarStyle == NavBarStyle.FLOATING) {
                    FloatingNavigationBar(
                        windowInsets = WindowInsets(0),
                        hasLabels = labelMode != NavLabelMode.NEVER,
                    ) {
                        visibleTabs.forEach { tab ->
                            val isSelected = tab == resolvedSelected
                            val showLabel = when (labelMode) {
                                NavLabelMode.ALWAYS -> true
                                NavLabelMode.SELECTED_ONLY -> isSelected
                                NavLabelMode.NEVER -> false
                            }
                            FloatingNavigationBarItem(
                                selected = isSelected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = tab.icon(),
                                        contentDescription = stringResource(tab.titleRes),
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                                label = if (labelMode == NavLabelMode.NEVER) {
                                    null
                                } else {
                                    {
                                        Text(
                                            text = stringResource(tab.titleRes),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                },
                                showLabel = showLabel,
                            )
                        }
                    }
                } else {
                    NavigationBar(windowInsets = WindowInsets(0)) {
                        visibleTabs.forEach { tab ->
                            val isSelected = tab == resolvedSelected
                            NavigationBarItem(
                                selected = isSelected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = tab.icon(),
                                        contentDescription = stringResource(tab.titleRes),
                                    )
                                },
                                label = if (labelMode == NavLabelMode.NEVER) {
                                    null
                                } else {
                                    {
                                        Text(
                                            text = stringResource(tab.titleRes),
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                },
                                alwaysShowLabel = labelMode == NavLabelMode.ALWAYS,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReorderableCollectionItemScope.NavbarTabEditorRow(
    tab: NavTabId,
    isVisible: Boolean,
    toggleEnabled: Boolean,
    isStartupTab: Boolean,
    onToggleVisible: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = MaterialTheme.padding.extraSmall)
                .padding(end = MaterialTheme.padding.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.DragHandle,
                contentDescription = null,
                modifier = Modifier
                    .padding(horizontal = MaterialTheme.padding.small, vertical = MaterialTheme.padding.medium)
                    .draggableHandle(),
            )
            Icon(
                imageVector = tab.icon(),
                contentDescription = null,
                tint = if (isVisible) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(end = MaterialTheme.padding.small),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = MaterialTheme.padding.small),
            ) {
                Text(
                    text = stringResource(tab.titleRes),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = when {
                    tab.lockedVisible -> stringResource(KMR.strings.pref_navbar_tab_required)
                    isStartupTab -> stringResource(KMR.strings.pref_navbar_tab_startup_badge)
                    !isVisible && !toggleEnabled -> null
                    !toggleEnabled -> stringResource(KMR.strings.pref_navbar_tab_min_required, NavTabPolicy.MIN_VISIBLE_TABS)
                    else -> null
                }
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Switch(
                checked = isVisible,
                onCheckedChange = onToggleVisible,
                enabled = toggleEnabled,
            )
        }
    }
}
