package eu.kanade.tachiyomi.ui.reader

internal enum class NavigationOverlayAction {
    SHOW,
    HIDE,
    NONE,
}

internal data class NavigationOverlayRequest(
    val show: Boolean,
    val remainingForce: Boolean,
)

internal fun navigationOverlayRequest(
    showOnStart: Boolean,
    force: Boolean,
): NavigationOverlayRequest = NavigationOverlayRequest(
    show = showOnStart || force,
    remainingForce = false,
)

internal fun navigationOverlayAction(
    isVisible: Boolean,
    firstLaunch: Boolean,
    showOnStart: Boolean,
    navigationEnabled: Boolean,
): NavigationOverlayAction = when {
    !navigationEnabled || !showOnStart -> {
        if (isVisible) NavigationOverlayAction.HIDE else NavigationOverlayAction.NONE
    }
    isVisible -> NavigationOverlayAction.NONE
    firstLaunch -> NavigationOverlayAction.SHOW
    else -> NavigationOverlayAction.SHOW
}
