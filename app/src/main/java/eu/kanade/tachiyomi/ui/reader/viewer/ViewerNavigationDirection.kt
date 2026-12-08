package eu.kanade.tachiyomi.ui.reader.viewer

enum class ViewerNavigationAction { MENU, FORWARD, BACKWARD }

enum class ViewerNavigationRegionType { MENU, PREV, NEXT, LEFT, RIGHT }

fun viewerNavigationAction(region: ViewerNavigationRegionType, isReversed: Boolean): ViewerNavigationAction =
    when (region) {
        ViewerNavigationRegionType.MENU -> ViewerNavigationAction.MENU
        ViewerNavigationRegionType.PREV -> ViewerNavigationAction.BACKWARD
        ViewerNavigationRegionType.NEXT -> ViewerNavigationAction.FORWARD
        ViewerNavigationRegionType.LEFT -> if (isReversed) ViewerNavigationAction.FORWARD else ViewerNavigationAction.BACKWARD
        ViewerNavigationRegionType.RIGHT -> if (isReversed) ViewerNavigationAction.BACKWARD else ViewerNavigationAction.FORWARD
    }
