package eu.kanade.tachiyomi.network

import tachiyomi.core.common.preference.SettingKey

// KMK -->
/** Keys owned by Cloudflare challenge handling. */
object CloudflareSettingKeys {
    val SHOW_SOLVE_POPUP = SettingKey("show_cloudflare_solve_popup", true)

    val all: List<SettingKey<*>> = listOf(SHOW_SOLVE_POPUP)
}
// KMK <--
