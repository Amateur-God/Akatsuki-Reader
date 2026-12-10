package eu.kanade.tachiyomi.data.database

import android.content.Context
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import exh.log.xLogE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// KMK -->
private const val DEFAULT_DATABASE_NAME = "tachiyomi.db"
private const val BACKUP_FILE_PREFIX = "tachiyomi-"
private const val MAX_BACKUPS = 3
private const val BACKUP_INTERVAL_MS = 24L * 60 * 60 * 1000
private const val PRAGMA_QUICK_CHECK = "PRAGMA quick_check(1)"

internal enum class IntegrityResult { OK, CORRUPT, FAILED }

/** Maps `PRAGMA quick_check`'s single value to what the startup pass should do about it. */
internal fun integrityResultOf(verdict: String?): IntegrityResult = when (verdict?.lowercase()) {
    "ok" -> IntegrityResult.OK
    null -> IntegrityResult.FAILED
    else -> IntegrityResult.CORRUPT
}

/** Quotes a path as a SQLite string literal for the consistent online snapshot command. */
internal fun vacuumIntoSql(path: String): String {
    require(path.isNotBlank() && !path.contains('\u0000')) { "Invalid VACUUM INTO path" }
    val escapedPath = path.replace("'", "''")
    return "VACUUM INTO '$escapedPath'"
}

/**
 * Runs [sql] on the app's own connection and returns column 0 of its first row.
 *
 * Top-level and Android-free so it can be asserted against a fake [SqlDriver]; reading `.value`
 * matters because SQLDelight's query result is lazy and a result nobody consumes never runs.
 */
internal fun SqlDriver.queryScalar(sql: String): String? {
    return executeQuery(
        identifier = null,
        sql = sql,
        mapper = { cursor ->
            val hasRow = cursor.next().value
            QueryResult.Value(if (hasRow) cursor.getString(0) else null)
        },
        parameters = 0,
    ).value
}

/**
 * Startup integrity checks and consistent local snapshots, all through the app's own [driver].
 * Corruption never replaces or renames a live database: [DatabaseRecoveryActivity] asks the user,
 * records a pending restore, and quits. App.onCreate applies it before the graph opens SQLDelight.
 */
class DatabaseMaintenanceManager(
    private val context: Context,
    private val driver: SqlDriver,
    private val databaseName: String = DEFAULT_DATABASE_NAME,
) {

    private val dbFile get() = context.getDatabasePath(databaseName)

    suspend fun performStartupMaintenance() = withContext(Dispatchers.IO) {
        if (!dbFile.exists()) return@withContext

        when (integrityCheckResult()) {
            IntegrityResult.OK -> refreshBackup()
            IntegrityResult.CORRUPT -> {
                xLogE("$databaseName failed the integrity check; requesting recovery before reopening")
                context.startActivity(DatabaseRecoveryActivity.createIntent(context, databaseName))
            }
            IntegrityResult.FAILED -> Unit
        }
    }

    private fun rawQueryScalar(sql: String): String? = driver.queryScalar(sql)

    private fun integrityCheckResult(): IntegrityResult =
        integrityResultOf(runCatching { rawQueryScalar(PRAGMA_QUICK_CHECK) }.getOrNull())

    private fun latestBackup(): File? = latestDatabaseBackup(context)

    /**
     * Returns a self-contained snapshot produced by SQLite itself. Unlike a checkpoint followed by
     * a raw copy, VACUUM INTO remains consistent while other connections continue to commit.
     */
    suspend fun prepareSnapshot(): File? = withContext(Dispatchers.IO) {
        if (!dbFile.isFile || dbFile.length() == 0L) return@withContext null
        val target = File(context.cacheDir, "$BACKUP_FILE_PREFIX${System.currentTimeMillis()}-export.db")
        vacuumInto(target).takeIf { it }?.let { target }
    }

    /** VACUUM INTO requires a nonexistent destination and raises on an inconsistent source. */
    private fun vacuumInto(target: File): Boolean {
        target.parentFile?.mkdirs()
        if (target.exists() && !target.delete()) return false
        return runCatching {
            rawQueryScalar(vacuumIntoSql(target.absolutePath))
            target.isFile && target.length() > 0L
        }.getOrElse {
            xLogE("Failed to snapshot $databaseName with VACUUM INTO", it)
            target.delete()
            false
        }
    }

    private fun refreshBackup() {
        val newest = latestBackup()
        if (newest != null && System.currentTimeMillis() - newest.lastModified() < BACKUP_INTERVAL_MS) return

        val directory = databaseBackupDirectory(context)
        val target = File(directory, "$BACKUP_FILE_PREFIX${System.currentTimeMillis()}.db")
        val staging = File(directory, "${target.name}.tmp")
        if (!vacuumInto(staging)) return
        if (staging.renameTo(target)) {
            pruneOldBackups()
        } else {
            staging.delete()
            xLogE("Failed to publish the $databaseName backup snapshot")
        }
    }

    private fun pruneOldBackups() {
        databaseBackupDirectory(context).listFiles()
            ?.filter { it.isFile && it.name.startsWith(BACKUP_FILE_PREFIX) && it.name.endsWith(".db") }
            ?.sortedByDescending { it.name }
            ?.drop(MAX_BACKUPS)
            ?.forEach { it.delete() }
    }
}
// KMK <--
