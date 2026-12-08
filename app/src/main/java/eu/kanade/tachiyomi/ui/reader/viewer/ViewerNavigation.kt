package eu.kanade.tachiyomi.ui.reader.viewer

import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.lang.invert
import mihon.app.di.globalAppGraph
import tachiyomi.i18n.MR

// KMK --> v60 supplies these at construction; defaults preserve the older viewers' no-arg API.
abstract class ViewerNavigation(
    var invertMode: ReaderPreferences.TappingInvertMode = ReaderPreferences.TappingInvertMode.NONE,
    val isReversed: Boolean = false,
) {
// KMK <--
    sealed class NavigationRegion(val nameRes: StringResource, val color: Int) {
        data object MENU : NavigationRegion(MR.strings.action_menu, Color.argb(0xCC, 0x95, 0x81, 0x8D))
        data object PREV : NavigationRegion(MR.strings.nav_zone_prev, Color.argb(0xCC, 0xFF, 0x77, 0x33))
        data object NEXT : NavigationRegion(MR.strings.nav_zone_next, Color.argb(0xCC, 0x84, 0xE2, 0x96))
        data object LEFT : NavigationRegion(MR.strings.nav_zone_left, Color.argb(0xCC, 0x7D, 0x11, 0x28))
        data object RIGHT : NavigationRegion(MR.strings.nav_zone_right, Color.argb(0xCC, 0xA6, 0xCF, 0xD5))
    }

    data class Region(
        val rectF: RectF,
        val type: NavigationRegion,
    ) {
        fun invert(invertMode: ReaderPreferences.TappingInvertMode): Region {
            if (invertMode == ReaderPreferences.TappingInvertMode.NONE) return this
            return this.copy(
                rectF = this.rectF.invert(invertMode),
            )
        }
    }

    private var constantMenuRegion: RectF = RectF(0f, 0f, 1f, 0.05f)

    protected abstract var regionList: List<Region>

    /** Returns regions with applied inversion. */
    fun getRegions(): List<Region> {
        return regionList.map { it.invert(invertMode) }
    }

    fun getAction(pos: PointF): NavigationRegion {
        val x = pos.x
        val y = pos.y
        val region = getRegions().find { it.rectF.contains(x, y) }
        return when {
            region != null -> region.type
            constantMenuRegion.contains(x, y) -> NavigationRegion.MENU
            else -> NavigationRegion.MENU
        }
    }

    // KMK -->
    /** Converts a physical tap-zone region to reading-direction movement. */
    fun actionOf(region: NavigationRegion): ViewerNavigationAction {
        val regionType = when (region) {
            NavigationRegion.MENU -> ViewerNavigationRegionType.MENU
            NavigationRegion.PREV -> ViewerNavigationRegionType.PREV
            NavigationRegion.NEXT -> ViewerNavigationRegionType.NEXT
            NavigationRegion.LEFT -> ViewerNavigationRegionType.LEFT
            NavigationRegion.RIGHT -> ViewerNavigationRegionType.RIGHT
        }
        return viewerNavigationAction(regionType, isReversed)
    }
    // KMK <--

    // KMK -->
    private val readerPreferences: ReaderPreferences by lazy { globalAppGraph.readerPreferences }
    protected val regionSize1
        get() = if (readerPreferences.smallerTapZone().get()) 0.25f else 0.33f
    protected val regionSize2 = 1f - regionSize1
    // KMK <--
}
