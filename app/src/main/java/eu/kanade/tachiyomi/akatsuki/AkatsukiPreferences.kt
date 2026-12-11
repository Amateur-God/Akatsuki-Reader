package eu.kanade.tachiyomi.akatsuki

import android.content.SharedPreferences
import androidx.core.content.edit
import eu.kanade.tachiyomi.source.sourcePreferences

/**
 * Akatsuki: connection settings for the Suwayomi (Akatsuki Reader Server) instance.
 *
 * Stored in the preferences of the built-in "Akatsuki Server" source, so they are edited on that source's
 * settings screen (Browse → Akatsuki Server → settings) and no app settings screen has to be patched.
 */
object AkatsukiPreferences {
    const val KEY_SERVER_URL = "akatsuki_server_url"
    const val KEY_USERNAME = "akatsuki_username"
    const val KEY_PASSWORD = "akatsuki_password"
    const val KEY_ENABLED = "akatsuki_enabled"
    const val KEY_MIRROR_REMOVALS = "akatsuki_mirror_removals"
    const val KEY_ACCESS_TOKEN = "akatsuki_access_token"
    const val KEY_REFRESH_TOKEN = "akatsuki_refresh_token"
    const val KEY_CACHED_SOURCES = "akatsuki_cached_sources"

    val prefs: SharedPreferences by lazy { sourcePreferences("source_$AKATSUKI_SERVER_SOURCE_ID") }

    /** Server root without a trailing slash, for example `http://192.168.1.10:4567`. Blank when unset. */
    val serverUrl: String
        get() = normalizeUrl(prefs.getString(KEY_SERVER_URL, "").orEmpty())

    val username: String get() = prefs.getString(KEY_USERNAME, "").orEmpty()
    val password: String get() = prefs.getString(KEY_PASSWORD, "").orEmpty()

    val enabled: Boolean get() = prefs.getBoolean(KEY_ENABLED, true)

    val isConfigured: Boolean get() = enabled && serverUrl.isNotBlank()

    /** Removing a manga from the app library also removes it from the server library. */
    val mirrorRemovals: Boolean get() = prefs.getBoolean(KEY_MIRROR_REMOVALS, true)

    var accessToken: String?
        get() = prefs.getString(KEY_ACCESS_TOKEN, null)
        set(value) = prefs.edit { putString(KEY_ACCESS_TOKEN, value) }

    var refreshToken: String?
        get() = prefs.getString(KEY_REFRESH_TOKEN, null)
        set(value) = prefs.edit { putString(KEY_REFRESH_TOKEN, value) }

    var cachedSources: String?
        get() = prefs.getString(KEY_CACHED_SOURCES, null)
        set(value) = prefs.edit { putString(KEY_CACHED_SOURCES, value) }

    fun clearTokens() {
        prefs.edit {
            remove(KEY_ACCESS_TOKEN)
            remove(KEY_REFRESH_TOKEN)
        }
    }

    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "http://$trimmed"
    }
}
