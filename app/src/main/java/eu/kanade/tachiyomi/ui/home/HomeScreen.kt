package eu.kanade.tachiyomi.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.result.LocalResultEventBus
import androidx.navigation3.runtime.result.ResultEffect
import androidx.navigation3.runtime.result.ResultEventBus
import androidx.navigation3.ui.NavDisplay
import eu.kanade.core.preference.asState
import eu.kanade.domain.ui.model.NavBarStyle
import eu.kanade.domain.ui.model.NavLabelMode
import eu.kanade.domain.ui.model.NavTabId
import eu.kanade.domain.ui.model.NavTabPolicy
import eu.kanade.domain.ui.model.NavigationRailAlignment
import eu.kanade.presentation.util.UiMotion
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.browse.BrowseSwitchToExtensionEventKey
import eu.kanade.tachiyomi.ui.browse.BrowseTab
import eu.kanade.tachiyomi.ui.history.HistoryTab
import eu.kanade.tachiyomi.ui.library.LibraryTab
import eu.kanade.tachiyomi.ui.library.LibraryTabSearchEventKey
import eu.kanade.tachiyomi.ui.more.MoreTab
import eu.kanade.tachiyomi.ui.updates.UpdatesTab
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.Serializable
import mihon.app.di.globalAppGraph
import mihon.core.navigation.DownloadQueueRoute
import mihon.core.navigation.LibraryUpdateErrorRoute
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.util.LocalBackStack
import mihon.core.navigation.util.LocalTopLevelBackStack
import mihon.core.navigation.util.TabOptions
import mihon.core.navigation.util.TopLevelBackStack
import mihon.presentation.core.util.isTabletUi
import soup.compose.material.motion.animation.materialFadeThroughIn
import soup.compose.material.motion.animation.materialFadeThroughOut
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.FloatingNavigationBar
import tachiyomi.presentation.core.components.material.FloatingNavigationBarItem
import tachiyomi.presentation.core.components.material.LocalFloatingNavBottomPadding
import tachiyomi.presentation.core.components.material.NavigationBar
import tachiyomi.presentation.core.components.material.NavigationRail
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.rememberPinnedTopBarScrollBehavior
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

@Serializable
sealed interface TopLevelRoute : NavKey {

    val tabId: NavTabId

    @Composable
    fun options(isSelected: Boolean): TabOptions

    @Serializable
    data object Library : TopLevelRoute {
        override val tabId: NavTabId get() = NavTabId.LIBRARY

        @Composable
        override fun options(isSelected: Boolean): TabOptions {
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_library_enter)
            return TabOptions(
                title = stringResource(MR.strings.label_library),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }
    }

    @Serializable
    data object Updates : TopLevelRoute {
        override val tabId: NavTabId get() = NavTabId.UPDATES

        @Composable
        override fun options(isSelected: Boolean): TabOptions {
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_updates_enter)
            return TabOptions(
                title = stringResource(MR.strings.label_recent_updates),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }
    }

    @Serializable
    data object History : TopLevelRoute {
        override val tabId: NavTabId get() = NavTabId.HISTORY

        @Composable
        override fun options(isSelected: Boolean): TabOptions {
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_history_enter)
            return TabOptions(
                title = stringResource(MR.strings.label_recent_manga),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }
    }

    @Serializable
    data object Browse : TopLevelRoute {
        override val tabId: NavTabId get() = NavTabId.BROWSE

        @Composable
        override fun options(isSelected: Boolean): TabOptions {
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_browse_enter)
            return TabOptions(
                title = stringResource(MR.strings.browse),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }
    }

    @Serializable
    data object More : TopLevelRoute {
        override val tabId: NavTabId get() = NavTabId.MORE

        @Composable
        override fun options(isSelected: Boolean): TabOptions {
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_more_enter)
            return TabOptions(
                title = stringResource(MR.strings.label_more),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }
    }
}

fun NavTabId.toTopLevelRoute(): TopLevelRoute = when (this) {
    NavTabId.LIBRARY -> TopLevelRoute.Library
    NavTabId.UPDATES -> TopLevelRoute.Updates
    NavTabId.HISTORY -> TopLevelRoute.History
    NavTabId.BROWSE -> TopLevelRoute.Browse
    NavTabId.MORE -> TopLevelRoute.More
}

@Composable
fun HomeScreen() {
    val topLevelBackStack = LocalTopLevelBackStack.current
    val backStack = LocalBackStack.current
    val resultEventBus = LocalResultEventBus.current
    val tabletUi = isTabletUi()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current

    val uiPreferences = remember { globalAppGraph.uiPreferences }
    val scope = rememberCoroutineScope()
    val navBarStyle by remember {
        uiPreferences.navBarStyle().asState(scope)
    }
    val labelMode by remember {
        uiPreferences.navBarLabelMode().asState(scope)
    }
    val orderedTabs by uiPreferences.navTabOrderFlow().collectAsState(initial = uiPreferences.getOrderedNavTabs())
    val hiddenTabs by uiPreferences.hiddenNavTabsFlow().collectAsState(initial = uiPreferences.getHiddenNavTabs())
    val visibleTabs = remember(orderedTabs, hiddenTabs) {
        NavTabPolicy.visibleTabs(orderedTabs, hiddenTabs).map { it.toTopLevelRoute() }
    }
    val autoHideOnScroll by remember {
        globalAppGraph.uiPreferences.navBarAutoHideOnScroll().asState(scope)
    }
    // SY <--
    // KMK -->
    val railAlignment by remember {
        uiPreferences.railButtonAlignment().asState(scope)
    }

    // Replaces the Voyager-era showBottomNavEvent channel.
    var bottomNavVisible by remember { mutableStateOf(true) }
    ResultEffect<ShowBottomNavEvent> {
        bottomNavVisible = it.visible
    }

    var hiddenByScroll by remember { mutableStateOf(false) }
    LaunchedEffect(topLevelBackStack.topLevelKey, autoHideOnScroll, bottomNavVisible) {
        hiddenByScroll = false
    }
    val effectiveBottomNavVisible = bottomNavVisible && !(!tabletUi && autoHideOnScroll && hiddenByScroll)

    val autoHideConnection = remember(tabletUi, autoHideOnScroll) {
        object : NestedScrollConnection {
            private var accumulatedDy = 0f

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (tabletUi || !autoHideOnScroll) return Offset.Zero
                val dy = consumed.y
                if (dy == 0f) {
                    if (available.y > 16f) {
                        accumulatedDy = 0f
                        hiddenByScroll = false
                    }
                    return Offset.Zero
                }
                if ((accumulatedDy > 0f && dy < 0f) || (accumulatedDy < 0f && dy > 0f)) {
                    accumulatedDy = 0f
                }
                accumulatedDy += dy
                if (accumulatedDy < -36f) {
                    hiddenByScroll = true
                    accumulatedDy = 0f
                } else if (accumulatedDy > 24f) {
                    hiddenByScroll = false
                    accumulatedDy = 0f
                }
                return Offset.Zero
            }
        }
    }
    // KMK <--

    val isFloatingPhoneNav = navBarStyle == NavBarStyle.FLOATING && !tabletUi

    // Keep resting floating bar clearance steady while visible in-session so hiding on scroll does
    // not shrink scroll contentPadding mid-gesture and cause list jumps.
    var floatingBarHeightPx by remember { mutableIntStateOf(0) }
    val floatingBottomInset = if (isFloatingPhoneNav && bottomNavVisible) {
        with(density) { floatingBarHeightPx.toDp() }
    } else {
        0.dp
    }

    Scaffold(
        topBarScrollBehavior = rememberPinnedTopBarScrollBehavior(),
        startBar = {
            if (tabletUi) {
                val alignment = when (railAlignment) {
                    NavigationRailAlignment.TOP -> Alignment.Top
                    NavigationRailAlignment.BOTTOM -> Alignment.Bottom
                    NavigationRailAlignment.CENTER -> Alignment.CenterVertically
                }
                NavigationRail(alignment = alignment) {
                    visibleTabs.fastForEach {
                        HomeNavigationRailItem(it, labelMode)
                    }
                }
            }
        },
        bottomBar = {
            if (!tabletUi) {
                if (isFloatingPhoneNav) {
                    AnimatedVisibility(
                        visible = effectiveBottomNavVisible,
                        enter = slideInVertically(tween(UiMotion.NAV_BAR_DURATION, easing = UiMotion.EMPHASIZED)) { it } +
                            fadeIn(tween(UiMotion.NAV_BAR_DURATION)),
                        exit = slideOutVertically(tween(UiMotion.NAV_BAR_DURATION, easing = UiMotion.EMPHASIZED)) { it } +
                            fadeOut(tween(UiMotion.NAV_BAR_DURATION)),
                    ) {
                        FloatingNavigationBar(
                            outerModifier = Modifier.onSizeChanged {
                                if (it.height > 0) floatingBarHeightPx = it.height
                            },
                            hasLabels = labelMode != NavLabelMode.NEVER,
                        ) {
                            visibleTabs.fastForEach {
                                HomeFloatingNavigationBarItem(it, labelMode)
                            }
                        }
                    }
                } else {
                    AnimatedVisibility(
                        visible = effectiveBottomNavVisible,
                        enter = expandVertically(tween(UiMotion.NAV_BAR_DURATION, easing = UiMotion.EMPHASIZED)),
                        exit = shrinkVertically(tween(UiMotion.NAV_BAR_DURATION, easing = UiMotion.EMPHASIZED)),
                    ) {
                        NavigationBar {
                            visibleTabs.fastForEach {
                                HomeNavigationBarItem(it, labelMode)
                            }
                        }
                    }
                }
            }
        },
        contentWindowInsets = WindowInsets(0),
    ) { contentPadding ->
        val boxPadding = if (isFloatingPhoneNav) {
            PaddingValues(
                start = contentPadding.calculateStartPadding(layoutDirection),
                top = contentPadding.calculateTopPadding(),
                end = contentPadding.calculateEndPadding(layoutDirection),
            )
        } else {
            contentPadding
        }
        CompositionLocalProvider(
            LocalFloatingNavBottomPadding provides floatingBottomInset,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(boxPadding)
                    .consumeWindowInsets(boxPadding)
                    .nestedScroll(autoHideConnection),
            ) {
                NavDisplay(
                    backStack = topLevelBackStack.backStack,
                    onBack = {
                        // KMK --> While a pushed route's transition still composes both displays,
                        // this inner handler outranks the outer one - a back press then belongs to
                        // the pushed route, not to the tab stack, mirroring the guard the Voyager
                        // TabNavigator had (`!navigator.canPop`).
                        if (backStack.size > 1) {
                            backStack.removeLastOrNull()
                        } else if (topLevelBackStack.backStack.size > 1) {
                            // Same stale-enabled race MainActivity's outer handler guards against:
                            // this handler's own tab stack can already have been popped to its last
                            // tab by the previous press, and TopLevelBackStack's start key is the
                            // floor here. removeLast() re-checks the size itself.
                            topLevelBackStack.removeLast()
                        }
                        // KMK <--
                    },
                    transitionSpec = { tabContentSpec },
                    popTransitionSpec = { tabContentSpec },
                    predictivePopTransitionSpec = { tabContentSpec },
                    entryProvider = entryProvider {
                        entry<TopLevelRoute.Library> {
                            LibraryTab()
                        }

                        entry<TopLevelRoute.Updates> {
                            UpdatesTab()
                        }

                        entry<TopLevelRoute.History> {
                            HistoryTab()
                        }

                        entry<TopLevelRoute.Browse> {
                            BrowseTab()
                        }

                        entry<TopLevelRoute.More> {
                            MoreTab()
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    ResultEffect<String>(resultKey = LibrarySearchEventKey) {
        topLevelBackStack.setTopLevel(TopLevelRoute.Library)
        resultEventBus.sendResult(
            resultKey = LibraryTabSearchEventKey,
            result = it,
        )
    }

    ResultEffect<TabEvent> {
        val route = when (it) {
            is TabEvent.Library -> TopLevelRoute.Library
            TabEvent.Updates -> TopLevelRoute.Updates
            TabEvent.History -> TopLevelRoute.History
            is TabEvent.Browse -> {
                if (it.toExtensions) {
                    resultEventBus.sendResult(
                        resultKey = BrowseSwitchToExtensionEventKey,
                        result = Unit,
                    )
                }
                TopLevelRoute.Browse
            }
            is TabEvent.More -> TopLevelRoute.More
        }
        topLevelBackStack.setTopLevel(route)

        if (it is TabEvent.Library && it.mangaIdToOpen != null) {
            backStack.add(MangaRoute(it.mangaIdToOpen))
        }
        if (it is TabEvent.More) {
            if (it.toDownloads) {
                backStack.add(DownloadQueueRoute)
                // KMK -->
            } else if (it.toLibraryUpdateErrors) {
                backStack.add(LibraryUpdateErrorRoute)
                // KMK <--
            }
        }
    }
}

private fun handleNavTabClick(
    tab: TopLevelRoute,
    selected: Boolean,
    topLevelBackStack: TopLevelBackStack,
    resultEventBus: ResultEventBus,
    lastClick: LongArray,
) {
    val now = System.currentTimeMillis()
    if (now - lastClick[0] < 160) return
    lastClick[0] = now
    if (!selected) {
        topLevelBackStack.setTopLevel(tab)
    } else {
        resultEventBus.sendResult(
            resultKey = TabReselectEventKey,
            result = Unit,
        )
    }
}

@Composable
private fun RowScope.HomeFloatingNavigationBarItem(
    tab: TopLevelRoute,
    labelMode: NavLabelMode,
) {
    val topLevelBackStack = LocalTopLevelBackStack.current
    val resultEventBus = LocalResultEventBus.current
    val selected = topLevelBackStack.topLevelKey == tab
    val lastClick = remember { longArrayOf(0L) }
    val showLabel = when (labelMode) {
        NavLabelMode.ALWAYS -> true
        NavLabelMode.SELECTED_ONLY -> selected
        NavLabelMode.NEVER -> false
    }
    FloatingNavigationBarItem(
        selected = selected,
        onClick = { handleNavTabClick(tab, selected, topLevelBackStack, resultEventBus, lastClick) },
        icon = { NavigationIconItem(tab, selected) },
        label = if (labelMode == NavLabelMode.NEVER) {
            null
        } else {
            {
                Text(
                    text = tab.options(selected).title,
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

@Composable
private fun RowScope.HomeNavigationBarItem(
    tab: TopLevelRoute,
    labelMode: NavLabelMode,
) {
    val topLevelBackStack = LocalTopLevelBackStack.current
    val resultEventBus = LocalResultEventBus.current
    val selected = topLevelBackStack.topLevelKey == tab
    val lastClick = remember { longArrayOf(0L) }
    NavigationBarItem(
        selected = selected,
        onClick = { handleNavTabClick(tab, selected, topLevelBackStack, resultEventBus, lastClick) },
        icon = { NavigationIconItem(tab, selected) },
        label = if (labelMode == NavLabelMode.NEVER) {
            null
        } else {
            {
                Text(
                    text = tab.options(selected).title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        alwaysShowLabel = labelMode == NavLabelMode.ALWAYS,
    )
}

@Composable
private fun HomeNavigationRailItem(
    tab: TopLevelRoute,
    labelMode: NavLabelMode,
) {
    val topLevelBackStack = LocalTopLevelBackStack.current
    val resultEventBus = LocalResultEventBus.current
    val selected = topLevelBackStack.topLevelKey == tab
    val lastClick = remember { longArrayOf(0L) }
    NavigationRailItem(
        selected = selected,
        onClick = { handleNavTabClick(tab, selected, topLevelBackStack, resultEventBus, lastClick) },
        icon = { NavigationIconItem(tab, selected) },
        label = if (labelMode == NavLabelMode.NEVER) {
            null
        } else {
            {
                Text(
                    text = tab.options(selected).title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        alwaysShowLabel = labelMode == NavLabelMode.ALWAYS,
    )
}

@Composable
private fun NavigationIconItem(tab: TopLevelRoute, selected: Boolean) {
    val options = tab.options(selected)
    BadgedBox(
        badge = {
            when {
                tab is TopLevelRoute.Updates -> {
                    val count by produceState(initialValue = 0) {
                        val pref = globalAppGraph.libraryPreferences
                        combine(
                            pref.newShowUpdatesCount().changes(),
                            pref.newUpdatesCount().changes(),
                        ) { show, count -> if (show) count else 0 }
                            .collectLatest { value = it }
                    }
                    if (count > 0) {
                        Badge {
                            val desc = pluralStringResource(
                                MR.plurals.notification_chapters_generic,
                                count = count,
                                count,
                            )
                            Text(
                                text = count.toString(),
                                modifier = Modifier.semantics { contentDescription = desc },
                            )
                        }
                    }
                }
                tab is TopLevelRoute.Browse -> {
                    val count by produceState(initialValue = 0) {
                        globalAppGraph.sourcePreferences.extensionUpdatesCount().changes()
                            .collectLatest { value = it }
                    }
                    if (count > 0) {
                        Badge {
                            val desc = pluralStringResource(
                                MR.plurals.update_check_notification_ext_updates,
                                count = count,
                                count,
                            )
                            Text(
                                text = count.toString(),
                                modifier = Modifier.semantics { contentDescription = desc },
                            )
                        }
                    }
                }
            }
        },
    ) {
        Icon(
            painter = options.icon!!,
            contentDescription = options.title,
            // TODO: https://issuetracker.google.com/u/0/issues/316327367
            tint = LocalContentColor.current,
        )
    }
}

sealed interface TabEvent {
    data class Library(val mangaIdToOpen: Long? = null) : TabEvent
    data object Updates : TabEvent
    data object History : TabEvent
    data class Browse(val toExtensions: Boolean = false) : TabEvent
    data class More(
        val toDownloads: Boolean,
        // KMK -->
        val toLibraryUpdateErrors: Boolean = false,
        // KMK <--
    ) : TabEvent
}

@Suppress("ConstPropertyName")
const val TabReselectEventKey = "TabReselectEventKey"

@Suppress("ConstPropertyName")
const val LibrarySearchEventKey = "LibrarySearchEventKey"

data class ShowBottomNavEvent(val visible: Boolean)

// KMK --> Same motion design the Voyager TabNavigator used: fade-through with the fork's
// UiMotion duration.
private val tabContentSpec = materialFadeThroughIn(
    initialScale = 1f,
    durationMillis = UiMotion.TAB_DURATION,
) togetherWith materialFadeThroughOut(durationMillis = UiMotion.TAB_DURATION)
// KMK <--
