package eu.kanade.domain.ui

import androidx.compose.material3.FabPosition
import com.materialkolor.PaletteStyle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.NavBarStyle
import eu.kanade.domain.ui.model.NavLabelMode
import eu.kanade.domain.ui.model.NavTabId
import eu.kanade.domain.ui.model.NavTabPolicy
import eu.kanade.domain.ui.model.NavigationRailAlignment
import eu.kanade.domain.ui.model.RemovedCoverRetention
import eu.kanade.domain.ui.model.StatsCoverStyle
import eu.kanade.domain.ui.model.TabletUiMode
import eu.kanade.domain.ui.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@SingleIn(AppScope::class)
@Inject
class UiPreferences(
    private val preferenceStore: PreferenceStore,
) {

    fun themeMode() = preferenceStore.getEnum("pref_theme_mode_key", ThemeMode.SYSTEM)

    fun appTheme() = preferenceStore.getEnum(
        "pref_app_theme",
        AppTheme.AKATSUKI, // Akatsuki: the brand theme until the user picks another
    )

    fun themeDarkAmoled() = preferenceStore.getBoolean("pref_theme_dark_amoled_key", false)

    // KMK -->
    fun colorTheme() = preferenceStore.getInt("pref_color_theme", 0xFFDF0090.toInt())

    fun customThemeStyle() = preferenceStore.getEnum("pref_custom_theme_style_key", PaletteStyle.Fidelity)

    fun themeCoverBased() = preferenceStore.getBoolean("pref_theme_cover_based_key", true)

    fun themeCoverBasedStyle() = preferenceStore.getEnum("pref_theme_cover_based_style_key", PaletteStyle.Vibrant)

    fun preloadLibraryColor() = preferenceStore.getBoolean("pref_preload_library_color_key", true)

    // KMK --> Covers outlive a library removal by this much, so re-adding a title does not re-download
    // an image already on disk. Three days covers the browse-then-add cycle this exists for, at a
    // fraction of what a week would sit on disk. IMMEDIATE restores the old drop-it-now behaviour.
    fun removedCoverRetention() = preferenceStore.getEnum("pref_removed_cover_retention_key", RemovedCoverRetention.THREE_DAYS)
    // KMK <--

    fun relativeTime() = preferenceStore.getBoolean("relative_time_v2", true)

    fun dateFormat() = preferenceStore.getString("app_date_format", "")

    fun tabletUiMode() = preferenceStore.getEnum("tablet_ui_mode", TabletUiMode.AUTOMATIC)

    // KMK -->
    fun railButtonAlignment() = preferenceStore.getEnum("pref_rail_button_alignment", NavigationRailAlignment.CENTER)
    // KMK <--

    fun imagesInDescription() = preferenceStore.getBoolean("pref_render_images_description", true)

    fun statsScreenCoverStyle() = preferenceStore.getEnum("stats_screen_cover_style", StatsCoverStyle.SQUARE)

    // SY -->

    fun expandFilters() = preferenceStore.getBoolean("eh_expand_filters", false)

    fun hideFeedTab() = preferenceStore.getBoolean("hide_latest_tab", false)

    fun feedTabInFront() = preferenceStore.getBoolean("latest_tab_position", false)

    // KMK -->
    fun expandRelatedMangas() = preferenceStore.getBoolean("expand_related_mangas", false)

    fun relatedMangasInOverflow() = preferenceStore.getBoolean("related_mangas_in_overflow", false)

    // KMK --> The scanlator-priority row is a full-width entry on the details page; a reader who
    // opens it rarely would rather keep the page short. Same shape as the Suggestions switch above.
    fun showScanlatorPriority() = preferenceStore.getBoolean("show_scanlator_priority", true)

    fun scanlatorPriorityInOverflow() = preferenceStore.getBoolean("scanlator_priority_in_overflow", false)
    // KMK <--

    fun showHomeOnRelatedMangas() = preferenceStore.getBoolean("show_home_on_related_mangas", true)

    fun readButtonPosition() = preferenceStore.getString("reading_button_position", FabPosition.End.toString())

    fun usePanoramaCoverFlow() = preferenceStore.getBoolean("use_panorama_cover_flow", false)

    fun usePanoramaCoverAlways() = preferenceStore.getBoolean("use_panorama_cover_grid", true)

    fun usePanoramaCoverMangaInfo() = preferenceStore.getBoolean("use_panorama_cover_manga_info", false)

    fun topAlignCover() = preferenceStore.getBoolean("top_align_cover", false)

    // Spinner over the details-page cover while it loads. Off keeps Mihon's behaviour: plain skeleton.
    fun mangaInfoCoverLoadingSpinner() = preferenceStore.getBoolean("manga_info_cover_loading_spinner", true)

    fun censorLewdManga() = preferenceStore.getBoolean("pref_censor_lewd_manga", false)

    fun showSequelPrequel() = preferenceStore.getBoolean(
        tachiyomi.domain.manga.model.SequelPrequelSettingKeys.KEY,
        tachiyomi.domain.manga.model.SequelPrequelSettingKeys.DEFAULT_ENABLED,
    )
    // KMK <--

    fun recommendsInOverflow() = preferenceStore.getBoolean("recommends_in_overflow", false)

    fun mergeInOverflow() = preferenceStore.getBoolean("merge_in_overflow", true)

    fun previewsRowCount() = preferenceStore.getInt("pref_previews_row_count", 4)

    fun useNewSourceNavigation() = preferenceStore.getBoolean("use_new_source_navigation", true)

    fun bottomBarLabels() = preferenceStore.getBoolean("pref_show_bottom_bar_labels", true)

    fun showNavUpdates() = preferenceStore.getBoolean("pref_show_updates_button", true)

    fun showNavHistory() = preferenceStore.getBoolean("pref_show_history_button", true)

    // SY <--

    // INKUMI --> Navigation bar style & customization
    fun navBarStyle() = preferenceStore.getEnum("pref_navbar_style", NavBarStyle.DOCKED)

    fun navBarLabelMode() = preferenceStore.getEnum("pref_navbar_label_mode", NavLabelMode.ALWAYS)

    fun navBarStartTab() = preferenceStore.getEnum("pref_nav_start_tab", NavTabId.LIBRARY)

    fun navTabOrder() = preferenceStore.getString("pref_nav_tab_order", "")

    fun hiddenNavTabs() = preferenceStore.getString("pref_nav_tabs_hidden", "")

    private fun navTabsLegacyMigrated() = preferenceStore.getBoolean("pref_nav_tabs_legacy_migrated", false)

    /**
     * Migrates SY boolean nav toggles into the unified order/visibility/label preferences once.
     * Idempotent and safe to call from any composition or ViewModel init.
     */
    fun ensureNavBarMigrated() {
        if (navTabsLegacyMigrated().get()) return
        if (!navBarLabelMode().isSet() && !bottomBarLabels().get()) {
            navBarLabelMode().set(NavLabelMode.SELECTED_ONLY)
        }
        if (!hiddenNavTabs().isSet()) {
            val initialHidden = buildSet {
                if (!showNavUpdates().get()) add(NavTabId.UPDATES)
                if (!showNavHistory().get()) add(NavTabId.HISTORY)
            }
            if (initialHidden.isNotEmpty()) {
                hiddenNavTabs().set(NavTabPolicy.serializeHidden(initialHidden))
            }
        }
        navTabsLegacyMigrated().set(true)
    }

    fun getOrderedNavTabs(): List<NavTabId> {
        ensureNavBarMigrated()
        return NavTabPolicy.parseOrder(navTabOrder().get())
    }

    fun getHiddenNavTabs(): Set<NavTabId> {
        ensureNavBarMigrated()
        return NavTabPolicy.parseHidden(hiddenNavTabs().get())
    }

    fun getVisibleNavTabs(): List<NavTabId> =
        NavTabPolicy.visibleTabs(getOrderedNavTabs(), getHiddenNavTabs())

    fun navTabOrderFlow(): Flow<List<NavTabId>> {
        ensureNavBarMigrated()
        return navTabOrder().changes().map { NavTabPolicy.parseOrder(it) }
    }

    fun hiddenNavTabsFlow(): Flow<Set<NavTabId>> {
        ensureNavBarMigrated()
        return hiddenNavTabs().changes().map { NavTabPolicy.parseHidden(it) }
    }

    fun setNavTabOrder(order: List<NavTabId>) {
        ensureNavBarMigrated()
        navTabOrder().set(NavTabPolicy.serializeOrder(order))
    }

    fun setNavTabVisible(tab: NavTabId, visible: Boolean): Boolean {
        ensureNavBarMigrated()
        val current = getHiddenNavTabs()
        if (!NavTabPolicy.canSetVisible(tab, visible, current)) return false
        val updated = NavTabPolicy.withVisibility(current, tab, visible)
        hiddenNavTabs().set(NavTabPolicy.serializeHidden(updated))
        when (tab) {
            NavTabId.UPDATES -> showNavUpdates().set(visible)
            NavTabId.HISTORY -> showNavHistory().set(visible)
            else -> {}
        }
        return true
    }

    fun setNavBarLabelMode(mode: NavLabelMode) {
        ensureNavBarMigrated()
        navBarLabelMode().set(mode)
        bottomBarLabels().set(mode == NavLabelMode.ALWAYS)
    }

    fun resolveStartNavTab(): NavTabId {
        ensureNavBarMigrated()
        return NavTabPolicy.resolveStartTab(navBarStartTab().get(), getVisibleNavTabs())
    }

    fun resetNavTabsCustomization() {
        ensureNavBarMigrated()
        navTabOrder().delete()
        hiddenNavTabs().delete()
        showNavUpdates().set(true)
        showNavHistory().set(true)
        navBarStartTab().set(NavTabId.LIBRARY)
    }
    // INKUMI <--

    companion object {
        fun dateFormat(format: String): DateTimeFormatter = when (format) {
            "" -> DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
            else -> DateTimeFormatter.ofPattern(format, Locale.getDefault())
        }
    }

    fun navBarAutoHideOnScroll() = preferenceStore.getBoolean("pref_navbar_auto_hide_scroll", false)

    fun headerAutoHideOnScroll() = preferenceStore.getBoolean("pref_header_auto_hide_scroll", false)
}
