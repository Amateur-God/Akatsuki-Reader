package eu.kanade.tachiyomi.data.database

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import kotlin.system.exitProcess

/** Asks before recovery; accepting records a marker and quits so the next open has no live driver. */
class DatabaseRecoveryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val databaseName = intent.getStringExtra(EXTRA_DATABASE_NAME) ?: return finish()
        val backup = latestDatabaseBackup(this)
        val dialog = AlertDialog.Builder(this)
            .setTitle(stringResource(KMR.strings.database_recovery_title))
            .setMessage(
                if (backup == null) {
                    stringResource(KMR.strings.database_recovery_no_backup)
                } else {
                    stringResource(KMR.strings.database_recovery_message, backup.name)
                },
            )
            .setNegativeButton(stringResource(MR.strings.action_cancel)) { _, _ -> finish() }
            .setOnCancelListener { finish() }

        if (backup == null) {
            dialog.setPositiveButton(stringResource(MR.strings.action_ok)) { _, _ -> finish() }
        } else {
            dialog.setPositiveButton(stringResource(KMR.strings.database_recovery_restore_quit)) { _, _ ->
                if (requestDatabaseRestore(this, databaseName)) {
                    Process.killProcess(Process.myPid())
                    exitProcess(0)
                } else {
                    finish()
                }
            }
        }
        dialog.show()
    }

    companion object {
        private const val EXTRA_DATABASE_NAME = "database_name"

        fun createIntent(context: Context, databaseName: String): Intent =
            Intent(context, DatabaseRecoveryActivity::class.java).apply {
                putExtra(EXTRA_DATABASE_NAME, databaseName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
    }
}
