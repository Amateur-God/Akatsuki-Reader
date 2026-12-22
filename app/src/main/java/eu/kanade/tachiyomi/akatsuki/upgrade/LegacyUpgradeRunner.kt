package eu.kanade.tachiyomi.akatsuki.upgrade

import android.content.Context
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanBackup
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.backup.BackupDecoder
import eu.kanade.tachiyomi.data.backup.BackupNotifier
import eu.kanade.tachiyomi.data.backup.create.creators.PreferenceBackupCreator
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.restore.BackupRestorer
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.source.sourcePreferences
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.system.cancelNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import mihon.core.archive.CbzCrypto
import net.zetetic.database.sqlcipher.driver.SQLCipherDriver
import okio.buffer
import okio.gzip
import okio.sink
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.storage.displayablePath
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// AK -->
/**
 * Converts the data [LegacyUpgrade] set aside: reads the old app's database and settings into the backup that app
 * would have written, then converts and restores it exactly as a backup file of the old app ([BackupRestorer]).
 *
 * The converted backup is saved first. The old data is deleted only after a restore without errors; until then every
 * start offers the upgrade again, and restoring over a restore that was cut short is safe.
 *
 * Runs for the process, not for a screen, so rotating the device does not restart it.
 */
internal object LegacyUpgradeRunner {

    sealed interface State {
        data object Idle : State
        data object Reading : State
        data object Restoring : State

        /** @property errors entries that could not be restored; the old data is still there when there are any. */
        data class Done(val report: List<String>, val errors: List<String>, val backupPath: String) : State
        data class Failed(val message: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** The user chose to go on without the old data for now. For this process only: the next start asks again. */
    @Volatile
    private var isPutOff = false

    /** Whether the upgrade covers the app: there is old data to convert, or its result is not confirmed yet. */
    fun isShown(context: Context): Boolean =
        !isPutOff && (_state.value != State.Idle || LegacyUpgrade.isPending(context))

    fun putOff() {
        isPutOff = true
    }

    fun startIfIdle(context: Context) {
        if (_state.compareAndSet(State.Idle, State.Reading)) launch(context.applicationContext)
    }

    fun retry(context: Context) {
        val current = _state.value
        val isOver = current is State.Failed || current is State.Done
        if (isOver && _state.compareAndSet(current, State.Reading)) launch(context.applicationContext)
    }

    private fun launch(context: Context) {
        scope.launch {
            _state.value = try {
                convert(context)
            } catch (e: Throwable) { // Running out of memory too: the user needs a way on
                logcat(LogPriority.ERROR, e) { "Could not convert the old app's data" }
                context.cancelNotification(Notifications.ID_RESTORE_PROGRESS)
                State.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private suspend fun convert(context: Context): State {
        // Without old data, what follows would take this app's own covers and edits for the old app's
        check(LegacyUpgrade.isPending(context)) { "There is no old data to convert" }
        val external = LegacyUpgrade.externalFiles(context) ?: throw IOException("The device's storage is not available")
        external.setAside()
        val files = LegacyUpgrade.files(context)
        val database = files.database(Injekt.get<SecurityPreferences>().encryptDatabase().get())
        val library = readLibrary(database, external.asideCovers)
        library.backup.backupPreferences = readPreferences(context, files.defaultPrefs)
        library.backup.backupSourcePreferences = files.sourcePrefs
            .map { BackupSourcePreferences(it.nameWithoutExtension, readPreferences(context, it)) }
            .filter { it.prefs.isNotEmpty() }

        var backupPath = ""
        var sourceKeys = emptyList<String>()
        val result = BackupRestorer(context, BackupNotifier(context), isSync = false)
            .restoreOldApp(library, RestoreOptions()) { converted ->
                backupPath = saveBackup(context, converted)
                sourceKeys = converted.backupSourcePreferences.map { it.sourceKey }
                _state.value = State.Restoring
            }
        context.cancelNotification(Notifications.ID_RESTORE_PROGRESS)
        // Settings are written in the background. An empty commit waits for that, and says whether all of it is on disk
        val settings = listOf(LegacyUpgrade.defaultPreferences(context)) + sourceKeys.map(::sourcePreferences)
        if (!settings.all { it.edit().commit() }) throw IOException("Could not save the settings")

        val errors = if (database?.hasOther == true) {
            result.errors + "The old app also had a second library, from before its database encryption setting was " +
                "last changed. It was not converted."
        } else {
            result.errors
        }
        if (errors.isEmpty()) LegacyUpgrade.finish(context)
        return State.Done(result.report, errors, backupPath)
    }

    private fun readLibrary(database: LegacyUpgradeFiles.OldDatabase?, customCovers: File): LegacyLibrary {
        if (database == null) {
            // The old app was installed but never got as far as making a library
            return LegacyLibrary(Backup(emptyList()), HyoukanBackup(), emptySet())
        }
        val connection = open(database.file, database.isEncrypted)
        try {
            return LegacyDatabaseReader(
                connection = connection,
                // As CoverCache names them
                customCoverOf = { id -> File(customCovers, DiskUtil.hashKeyForDisk(id.toString())) },
            ).read()
        } finally {
            connection.close()
        }
    }

    private fun open(database: File, isEncrypted: Boolean): SQLiteConnection =
        if (isEncrypted) {
            System.loadLibrary("sqlcipher")
            SQLCipherDriver(CbzCrypto.getDecryptedPasswordSql(), null, null).open(database.path)
        } else {
            BundledSQLiteDriver().open(database.path)
        }

    /** Reads a settings file that was set aside, by letting the system load a copy of it. */
    private fun readPreferences(context: Context, file: File): List<BackupPreference> {
        if (!file.exists()) return emptyList()
        val name = "legacy_upgrade_${file.nameWithoutExtension}"
        val copy = File(File(context.dataDir, "shared_prefs"), "$name.xml")
        return try {
            file.copyTo(copy, overwrite = true)
            val values = context.getSharedPreferences(name, Context.MODE_PRIVATE).all
            with(PreferenceBackupCreator()) { values.toBackupPreferences() }
        } finally {
            context.deleteSharedPreferences(name)
        }
    }

    /**
     * Saves the converted library as a normal backup, next to the automatic ones, or in the app's own folder when the
     * storage folder cannot be used. Without the private settings (logins), like any backup by default.
     *
     * @return where it is.
     */
    private fun saveBackup(context: Context, backup: Backup): String {
        fun List<BackupPreference>.withoutPrivate() = filterNot { Preference.isPrivate(it.key) }
        val bytes = Injekt.get<ProtoBuf>().encodeToByteArray(
            Backup.serializer(),
            backup.copy(
                backupPreferences = backup.backupPreferences.withoutPrivate(),
                backupSourcePreferences = backup.backupSourcePreferences
                    .map { it.copy(prefs = it.prefs.withoutPrivate()) },
            ),
        )
        val name = "akatsuki_upgrade_" + SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.ENGLISH).format(Date()) + ".tachibk"
        val directories = listOf(
            { Injekt.get<StorageManager>().getAutomaticBackupsDirectory() },
            { UniFile.fromFile(context.getExternalFilesDir("backup") ?: File(context.filesDir, "backup").apply { mkdirs() }) },
        )
        for (directory in directories) {
            try {
                val folder = directory() ?: continue
                folder.findFile(name)?.delete()
                val file = folder.createFile(name) ?: continue
                file.openOutputStream().sink().gzip().buffer().use { it.write(bytes) }
                val saved = BackupDecoder(context).decode(file.uri)
                if (saved.backupManga.size == backup.backupManga.size) return file.displayablePath
                file.delete()
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Could not save the converted backup here" }
            }
        }
        throw IOException("Could not save a backup of the old library")
    }
}
// AK <--
