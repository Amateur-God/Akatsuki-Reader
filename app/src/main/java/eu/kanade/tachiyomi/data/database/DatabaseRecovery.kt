package eu.kanade.tachiyomi.data.database

import android.content.Context
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File

// KMK -->
private const val RECOVERY_MARKER = "database_restore.pending"

internal fun latestDatabaseBackup(context: Context): File? =
    databaseBackupDirectory(context).listFiles()
        ?.filter { it.isFile && validBackupName(it.name) }
        ?.maxByOrNull { it.name }

/** Records intent only. No database or WAL file is touched while the live driver owns them. */
internal fun requestDatabaseRestore(context: Context, databaseName: String): Boolean {
    val backup = latestDatabaseBackup(context) ?: return false
    if (!validDatabaseName(databaseName)) return false
    return runCatching {
        val marker = recoveryMarker(context, databaseName)
        marker.parentFile?.mkdirs()
        marker.writeText(backup.name)
        true
    }.getOrDefault(false)
}

/**
 * Applies a user-approved restore before [mihon.app.di.AppBindings.providesSqlDriver] can open the
 * database. Called from App.onCreate before the graph exists; never call it with a live driver.
 */
internal fun restoreRequestedDatabase(context: Context, databaseName: String): Boolean {
    val marker = recoveryMarker(context, databaseName)
    if (!marker.isFile) return false
    if (!validDatabaseName(databaseName)) {
        marker.delete()
        return false
    }

    val backupName = runCatching { marker.readText().trim() }.getOrNull()
    if (backupName == null || !validBackupName(backupName)) {
        marker.delete()
        return false
    }
    val backup = File(databaseBackupDirectory(context), backupName)
    if (!backup.isFile || backup.length() == 0L) {
        marker.delete()
        return false
    }

    val database = context.getDatabasePath(databaseName)
    val staging = File(database.absolutePath + ".restore-staging")
    val quarantine = File(database.absolutePath + ".corrupt-" + System.currentTimeMillis())
    return runCatching {
        staging.delete()
        backup.copyTo(staging, overwrite = true)

        val hadOriginal = database.exists()
        if (hadOriginal && !database.renameTo(quarantine)) {
            error("Could not quarantine the corrupt database")
        }
        if (!staging.renameTo(database)) {
            if (hadOriginal) quarantine.renameTo(database)
            error("Could not install the restored database")
        }

        // Safe only because the graph and its SQLDelight driver do not exist yet in this process.
        File(database.absolutePath + "-wal").delete()
        File(database.absolutePath + "-shm").delete()
        staging.delete()
        marker.delete()
        context.logcat(LogPriority.ERROR) { "Restored $databaseName from $backupName before opening the database" }
        true
    }.getOrElse {
        staging.delete()
        marker.delete()
        context.logcat(LogPriority.ERROR, it) { "Failed to restore $databaseName from $backupName" }
        false
    }
}

internal fun databaseBackupDirectory(context: Context): File = File(context.filesDir, "database_backup")

private fun recoveryMarker(context: Context, databaseName: String): File =
    File(context.filesDir, "$RECOVERY_MARKER.$databaseName")

private fun validDatabaseName(name: String): Boolean =
    name.isNotBlank() && name == File(name).name && name != "." && name != ".."

private fun validBackupName(name: String): Boolean =
    validDatabaseName(name) && name.startsWith("tachiyomi-") && name.endsWith(".db")
// KMK <--
