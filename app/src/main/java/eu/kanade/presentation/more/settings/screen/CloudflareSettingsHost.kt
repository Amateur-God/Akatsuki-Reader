package eu.kanade.presentation.more.settings.screen

import eu.kanade.presentation.more.settings.framework.SettingDefinition
import eu.kanade.presentation.more.settings.framework.switchSetting
import eu.kanade.tachiyomi.network.CloudflareSettingKeys
import tachiyomi.core.common.preference.SettingHost
import tachiyomi.core.common.preference.SettingsRegistry
import tachiyomi.i18n.kmk.KMR

// KMK -->
/** Modular settings for Cloudflare challenge handling. */
object CloudflareSettingsHost : SettingHost {
    override val settingKeys = CloudflareSettingKeys.all

    init {
        SettingsRegistry.register(this)
    }

    val cloudflareSolvePopup: SettingDefinition<Boolean> = switchSetting(
        key = CloudflareSettingKeys.SHOW_SOLVE_POPUP,
        titleRes = KMR.strings.pref_cloudflare_solve_popup,
        subtitleRes = KMR.strings.pref_cloudflare_solve_popup_summary,
    )

    val items: List<SettingDefinition<*>> = listOf(cloudflareSolvePopup)
}
// KMK <--
