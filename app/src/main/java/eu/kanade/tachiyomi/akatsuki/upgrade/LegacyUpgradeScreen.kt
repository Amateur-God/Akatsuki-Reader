package eu.kanade.tachiyomi.akatsuki.upgrade

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import eu.kanade.tachiyomi.data.BackupRestoreStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.InfoScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException

// AK -->
/**
 * Covers the app on the first start after installing over the previous Akatsuki app, until its data is converted
 * ([LegacyUpgradeRunner]).
 *
 * @param onSkip leaves the upgrade for the next start, offered only after it failed. The old data stays set aside.
 */
@Composable
internal fun LegacyUpgradeScreen(onSkip: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by LegacyUpgradeRunner.state.collectAsState()
    LaunchedEffect(Unit) { LegacyUpgradeRunner.startIfIdle(context) }

    when (val current = state) {
        LegacyUpgradeRunner.State.Idle,
        LegacyUpgradeRunner.State.Reading,
        LegacyUpgradeRunner.State.Restoring,
        -> Running(isRestoring = current == LegacyUpgradeRunner.State.Restoring)

        is LegacyUpgradeRunner.State.Done -> InfoScreen(
            icon = Icons.Outlined.SystemUpdateAlt,
            headingText = stringResource(KMR.strings.legacy_upgrade_done),
            subtitleText = if (current.errors.isEmpty()) {
                stringResource(KMR.strings.legacy_upgrade_done_summary, current.backupPath)
            } else {
                stringResource(KMR.strings.legacy_upgrade_errors_summary, current.errors.size, current.backupPath)
            },
            acceptText = stringResource(KMR.strings.legacy_upgrade_continue),
            onAcceptClick = {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        try {
                            LegacyUpgrade.finish(context)
                        } catch (e: IOException) {
                            // Still marked as there, so the next start offers the upgrade again
                            logcat(LogPriority.ERROR, e) { "Could not delete the old app's data" }
                        }
                    }
                    restartApp(context)
                }
            },
            rejectText = stringResource(MR.strings.action_retry).takeIf { current.errors.isNotEmpty() },
            onRejectClick = { LegacyUpgradeRunner.retry(context) },
        ) {
            val lines = current.errors + current.report
            lines.take(MAX_LINES).forEach {
                Text(text = it, style = MaterialTheme.typography.bodySmall)
            }
            if (lines.size > MAX_LINES) {
                Text(
                    text = stringResource(KMR.strings.legacy_upgrade_more_lines, lines.size - MAX_LINES),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        is LegacyUpgradeRunner.State.Failed -> InfoScreen(
            icon = Icons.Outlined.ErrorOutline,
            headingText = stringResource(KMR.strings.legacy_upgrade_failed),
            subtitleText = stringResource(KMR.strings.legacy_upgrade_failed_summary),
            acceptText = stringResource(MR.strings.action_retry),
            onAcceptClick = { LegacyUpgradeRunner.retry(context) },
            rejectText = stringResource(MR.strings.action_not_now),
            onRejectClick = onSkip,
        ) {
            Text(text = current.message, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Running(isRestoring: Boolean) {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    InfoScreen(
        icon = Icons.Outlined.SystemUpdateAlt,
        headingText = stringResource(KMR.strings.legacy_upgrade_title),
        subtitleText = stringResource(KMR.strings.legacy_upgrade_summary),
        acceptText = stringResource(KMR.strings.legacy_upgrade_continue),
        onAcceptClick = {},
        canAccept = false,
    ) {
        val modifier = Modifier.fillMaxWidth().padding(vertical = MaterialTheme.padding.medium)
        if (isRestoring) {
            val progress by Injekt.get<BackupRestoreStatus>().progress.collectAsState()
            LinearProgressIndicator(progress = { progress }, modifier = modifier)
        } else {
            LinearProgressIndicator(modifier = modifier)
        }
    }
}

private const val MAX_LINES = 200

/** Starts over in a new process: this one's caches and sources were made before the old settings were restored. */
private fun restartApp(context: Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
    context.startActivity(Intent.makeRestartActivityTask(launch?.component))
    Runtime.getRuntime().exit(0)
}
// AK <--
