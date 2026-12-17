package eu.kanade.presentation.more.settings.screen

/**
 * Single source of truth for the list of searchable settings screens.
 *
 * Previously this list was hardcoded in `SettingsSearchScreen` while the settings hub
 * (`SettingsMainScreen.items`) kept its own parallel list, so adding a screen meant
 * editing two files. Screen registration now happens here:
 *
 * - Full category entries (hub + search): add the screen here AND an `Item` in
 *   `SettingsMainScreen.items` (which additionally carries icon/subtitle UI metadata).
 * - Search-only coverage is automatic: `SettingsSearchScreen` indexes this list.
 *
 * Keep this list in sync with `SettingsMainScreen.items` — every hub screen that
 * implements [SearchableSettings] must appear here.
 */
object SettingsCatalog {

    val searchableScreens: List<SearchableRoute> = listOf(
        SettingsAppearanceRoute,
        // KMK -->
        SettingsAppIdentityRoute,
        // KMK <--
        SettingsLibraryRoute,
        SettingsReaderRoute,
        // KMK -->
        // The book reader's typography. Also reachable as the reader's own *Reading appearance* tab;
        // this is the copy a reader can find without a book open.
        SettingsBookReadingRoute,
        // KMK <--
        SettingsDownloadRoute,
        SettingsTrackingRoute,
        // AM (CONNECTIONS) -->
        SettingsConnectionRoute,
        SettingsDiscordRoute,
        SettingsWebhookRoute,
        // <-- AM (CONNECTIONS)
        SettingsBrowseRoute,
        SettingsDataRoute,
        SettingsSecurityRoute,
        // SY -->
        SettingsEhRoute,
        // SY <--
        // KMK -->
        SettingsAchievementsRoute,
        SettingsSourceHealthRoute,
        SettingsNovelPluginsRoute,
        // KMK <--
        SettingsAdvancedRoute,
    )
}
// KMK <--
