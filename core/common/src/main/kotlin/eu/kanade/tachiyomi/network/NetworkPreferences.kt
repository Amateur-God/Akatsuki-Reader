package eu.kanade.tachiyomi.network

import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class NetworkPreferences(
    private val preferenceStore: PreferenceStore,
) {

    /* KMK --> fun verboseLogging(): Preference<Boolean> {
        return preferenceStore.getBoolean("verbose_logging", verboseLogging)
    } KMK <-- */

    fun dohProvider(): Preference<Int> {
        return preferenceStore.getInt("doh_provider", -1)
    }

    fun defaultUserAgent(): Preference<String> {
        return preferenceStore.getString(
            "default_user_agent",
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/149.0.0.0 Mobile Safari/537.36",
        )
    }

    // AK --> FlareSolverr and the Cloudflare challenge popup. The keys of the four settings match the Hyoukan-based
    // Akatsuki app, so its backups restore them; the two User-Agent loan keys are new.
    val enableFlareSolverr: Preference<Boolean> = preferenceStore.getBoolean("enable_flare_solverr", false)

    val flareSolverrUrl: Preference<String> = preferenceStore.getString("flare_solverr_url", "http://localhost:8191/v1")

    val showCloudflareBypassBanner: Preference<Boolean> =
        preferenceStore.getBoolean("show_cloudflare_bypass_banner", true)

    /** Show in-app verification for Cloudflare checks that need a person; when off, only automatic solving runs. */
    val showCloudflareSolvePopup: Preference<Boolean> =
        preferenceStore.getBoolean("show_cloudflare_solve_popup", true)

    /**
     * The User-Agent FlareSolverr last put into [defaultUserAgent], and what that setting held before. FlareSolverr
     * only borrows the setting: when it fails, the previous value goes back, unless the user has changed it since.
     * Backed up with [defaultUserAgent], so a restored borrowed value can still be given back.
     */
    val flareSolverrAdoptedUserAgent: Preference<String> =
        preferenceStore.getString("flare_solverr_adopted_user_agent", "")

    /** Unset when [defaultUserAgent] was unset (the stock User-Agent) before FlareSolverr borrowed it. */
    val flareSolverrPreviousUserAgent: Preference<String> =
        preferenceStore.getString("flare_solverr_previous_user_agent", "")
    // AK <--
}
