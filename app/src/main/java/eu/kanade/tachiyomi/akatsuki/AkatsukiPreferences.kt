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
    /** Legacy plain-text key; only read once to migrate. */
    const val KEY_PASSWORD = "akatsuki_password"
    const val KEY_PASSWORD_ENCRYPTED = "akatsuki_password_enc"
    const val KEY_ENABLED = "akatsuki_enabled"
    const val KEY_MIRROR_REMOVALS = "akatsuki_mirror_removals"
    const val KEY_ACCESS_TOKEN = "akatsuki_access_token"
    const val KEY_REFRESH_TOKEN = "akatsuki_refresh_token"
    const val KEY_CACHED_SOURCES = "akatsuki_cached_sources"
    const val KEY_PENDING_READ_PUSH = "akatsuki_pending_read_push"
    const val KEY_LIBRARY_BASELINE = "akatsuki_library_baseline"
    const val KEY_LIBRARY_BASELINE_SERVER = "akatsuki_library_baseline_server"
    const val KEY_DUPLICATE_REPAIR_DONE = "akatsuki_duplicate_repair_v3_done"
    const val KEY_MIGRATION_SEQ = "akatsuki_migration_seq"

    val prefs: SharedPreferences by lazy { sourcePreferences("source_$AKATSUKI_SERVER_SOURCE_ID") }

    /** Server root without a trailing slash, for example `http://192.168.1.10:4567`. Blank when unset. */
    val serverUrl: String
        get() = normalizeUrl(prefs.getString(KEY_SERVER_URL, "").orEmpty())

    val username: String get() = prefs.getString(KEY_USERNAME, "").orEmpty()
    /**
     * The password is kept encrypted under [KEY_PASSWORD_ENCRYPTED]. A plain value left under [KEY_PASSWORD] by
     * an earlier build is encrypted and removed the first time it is read.
     */
    var password: String
        get() {
            prefs.getString(KEY_PASSWORD, null)?.let { legacy ->
                password = legacy
                return legacy
            }
            val stored = prefs.getString(KEY_PASSWORD_ENCRYPTED, "").orEmpty()
            return AkatsukiSecretStore.decrypt(stored).orEmpty()
        }
        set(value) = prefs.edit {
            putString(KEY_PASSWORD_ENCRYPTED, AkatsukiSecretStore.encrypt(value))
            remove(KEY_PASSWORD)
        }

    val hasPassword: Boolean
        get() = prefs.getString(KEY_PASSWORD_ENCRYPTED, "").orEmpty().isNotEmpty() ||
            !prefs.getString(KEY_PASSWORD, null).isNullOrEmpty()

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

    /** App manga ids moved onto a server source whose read chapters still have to be marked read on the server. */
    val pendingReadPush: Set<Long>
        get() = prefs.getStringSet(KEY_PENDING_READ_PUSH, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    @Synchronized
    fun addPendingReadPush(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        prefs.edit { putStringSet(KEY_PENDING_READ_PUSH, (pendingReadPush + ids).map { it.toString() }.toSet()) }
    }

    @Synchronized
    fun removePendingReadPush(id: Long) {
        prefs.edit { putStringSet(KEY_PENDING_READ_PUSH, (pendingReadPush - id).map { it.toString() }.toSet()) }
    }

    /**
     * The server-source library entries ("sourceId<TAB>url") the app and the server both had at the last library
     * sync, for [serverUrl]; null when there was none for this server yet. It tells an entry added on one side from
     * one removed on the other.
     */
    val libraryBaseline: Set<String>?
        get() = prefs.getStringSet(KEY_LIBRARY_BASELINE, null)
            ?.takeIf { prefs.getString(KEY_LIBRARY_BASELINE_SERVER, null) == serverUrl }

    fun setLibraryBaseline(entries: Set<String>) {
        prefs.edit {
            putStringSet(KEY_LIBRARY_BASELINE, entries)
            putString(KEY_LIBRARY_BASELINE_SERVER, serverUrl)
        }
    }

    /**
     * The last server migration (its seq) the app applied, as `server url\tseq`; null before the first, or for
     * another server.
     */
    var migrationSeq: Long?
        get() = prefs.getString(KEY_MIGRATION_SEQ, null)
            ?.takeIf { it.substringBefore('\t') == serverUrl }
            ?.substringAfter('\t')
            ?.toLongOrNull()
        set(value) = prefs.edit {
            if (value == null) remove(KEY_MIGRATION_SEQ) else putString(KEY_MIGRATION_SEQ, "$serverUrl\t$value")
        }

    /** Whether the one-time merge of empty copies made by v2.0.7.3's first library sync has run. */
    var duplicateRepairDone: Boolean
        get() = prefs.getBoolean(KEY_DUPLICATE_REPAIR_DONE, false)
        set(value) = prefs.edit { putBoolean(KEY_DUPLICATE_REPAIR_DONE, value) }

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
