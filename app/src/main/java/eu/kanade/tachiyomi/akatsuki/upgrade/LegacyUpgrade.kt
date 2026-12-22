package eu.kanade.tachiyomi.akatsuki.upgrade

import android.content.Context
import android.content.SharedPreferences
import tachiyomi.core.common.preference.Preference
import tachiyomi.data.Database
import java.io.File
import java.io.IOException

// AK -->
/**
 * Installing this app over the previous Akatsuki app (built on Hyoukan): on the first start the old app's data is set
 * aside ([setAsideIfNeeded]), and [LegacyUpgradeRunner] converts it behind LegacyUpgradeScreen the way restoring a
 * backup of the old app does.
 */
object LegacyUpgrade {

    /**
     * App state (never in a backup) that is still true after installing over the old app: where the user's files are,
     * that onboarding is done, which extensions are trusted, that this device synced before and its sync login, and
     * the passwords, whose keystore keys both apps share. With those, an encrypted database can be read and the new
     * one is encrypted the same way.
     */
    private val KEPT_APP_STATE = setOf(
        "storage_dir",
        "onboarding_complete",
        "trusted_extensions",
        "encrypt_database",
        "sql_password",
        "cbz_password",
        "password_protect_downloads",
        "last_sync_timestamp",
        "unique_device_id",
        "connection_google_drive_access_token",
        "connection_google_drive_refresh_token",
    ).mapTo(HashSet()) { Preference.appStateKey(it) }

    private val LAST_VERSION_CODE = Preference.appStateKey("eh_last_version_code")

    /**
     * Sets the old app's data aside if it is there. Has to run before anything opens the database or the settings:
     * from Application.attachBaseContext, in the main process only. A failure is thrown: the old data is intact then,
     * and going on would open it with the wrong schema.
     */
    fun setAsideIfNeeded(context: Context) {
        if (processName() != context.packageName) return
        val files = files(context)
        when (files.state) {
            LegacyUpgradeFiles.State.READY -> return
            LegacyUpgradeFiles.State.DELETING -> {
                try {
                    finish(context)
                } catch (_: IOException) {
                    // A full disk, say. The library is converted already, so only the clean-up waits for the next start
                }
                return
            }
            LegacyUpgradeFiles.State.NONE, LegacyUpgradeFiles.State.MOVING -> Unit
        }
        val prefs = defaultPreferences(context)
        val isNeeded = files.state == LegacyUpgradeFiles.State.MOVING ||
            files.isOldAppData(prefs.lastVersionCode(), Database.Schema.version)
        if (!isNeeded) return

        files.setAside(
            resetDefaultPrefs = {
                val kept = prefs.all.filterKeys { it in KEPT_APP_STATE }
                val isSaved = prefs.edit().clear().putAll(kept).commit()
                check(isSaved) { "Could not reset the settings" }
            },
        )
        try {
            externalFiles(context)?.setAside()
        } catch (_: IOException) {
            // External storage may not be there yet: the conversion does this again, and stops if it still fails
        }
    }

    fun isPending(context: Context): Boolean = files(context).state == LegacyUpgradeFiles.State.READY

    internal fun files(context: Context) = LegacyUpgradeFiles(
        root = File(context.filesDir, "legacy-upgrade"),
        databases = context.getDatabasePath(LegacyUpgradeFiles.PLAIN_DATABASE).parentFile!!,
        sharedPrefs = File(context.dataDir, "shared_prefs"),
        defaultPrefsName = defaultPreferencesName(context),
    )

    internal fun externalFiles(context: Context): LegacyUpgradeExternalFiles? =
        context.getExternalFilesDir(null)?.let { LegacyUpgradeExternalFiles(it) }

    /** Deletes the old app's data, if there still is any. */
    internal fun finish(context: Context) {
        files(context).delete(
            deleteExternal = {
                val external = externalFiles(context)
                external?.delete()
                external != null
            },
        )
    }

    internal fun defaultPreferences(context: Context): SharedPreferences =
        context.getSharedPreferences(defaultPreferencesName(context), Context.MODE_PRIVATE)

    // As PreferenceManager.getDefaultSharedPreferencesName, which is not public
    private fun defaultPreferencesName(context: Context) = context.packageName + "_preferences"

    private fun SharedPreferences.lastVersionCode(): Int = all[LAST_VERSION_CODE] as? Int ?: 0

    @Suppress("UNCHECKED_CAST")
    private fun SharedPreferences.Editor.putAll(values: Map<String, *>): SharedPreferences.Editor {
        values.forEach { (key, value) ->
            when (value) {
                is Boolean -> putBoolean(key, value)
                is Float -> putFloat(key, value)
                is Int -> putInt(key, value)
                is Long -> putLong(key, value)
                is String -> putString(key, value)
                is Set<*> -> putStringSet(key, value as Set<String>)
            }
        }
        return this
    }

    // Application.getProcessName needs Android 9
    private fun processName(): String =
        File("/proc/self/cmdline").readText().substringBefore('\u0000')
}
// AK <--
