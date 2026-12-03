package eu.kanade.tachiyomi.ui.reader.viewer.navigation

import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation

/**
 * Visualization of default state without any inversion
 * +---+---+---+
 * | M | M | M |   P: Previous
 * +---+---+---+
 * | M | M | M |   M: Menu
 * +---+---+---+
 * | M | M | M |   N: Next
 * +---+---+---+
*/
class DisabledNavigation(
    invertMode: ReaderPreferences.TappingInvertMode = ReaderPreferences.TappingInvertMode.NONE,
    isReversed: Boolean = false,
) : ViewerNavigation(invertMode, isReversed) {

    override var regionList: List<Region> = emptyList()
}
