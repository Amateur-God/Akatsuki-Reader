package eu.kanade.tachiyomi.akatsuki

import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Akatsuki: the "Move library to server" entry on the Akatsuki Server settings screen. */
internal fun addLibraryMovePreference(screen: PreferenceScreen, scope: CoroutineScope) {
    val context = screen.context
    val main = Handler(Looper.getMainLooper())
    val preference = Preference(context).apply {
        title = "Move library to server"
        summary = AkatsukiLibraryMove.lastStatus
            ?: "After restoring a backup: install its extensions on the server and move every entry to the " +
            "server's sources, keeping read progress, categories and trackers"
    }
    AkatsukiLibraryMove.onProgress = { message -> main.post { preference.summary = message } }
    preference.setOnPreferenceClickListener {
        if (AkatsukiLibraryMove.isRunning) return@setOnPreferenceClickListener true
        preference.summary = "Checking the library…"
        scope.launch {
            val count = runCatching { AkatsukiLibraryMove.candidates().size }.getOrDefault(0)
            withContext(Dispatchers.Main) {
                if (count == 0) {
                    preference.summary = "Nothing to move: every library entry already uses a server source."
                    return@withContext
                }
                AlertDialog.Builder(context)
                    .setTitle("Move $count entries to the server?")
                    .setMessage(
                        "The server installs the extensions these entries come from, and each entry is moved to " +
                            "the matching server source with its read progress, history, categories, trackers " +
                            "and notes.\n\nThe moved entries are added to the server library. If \"Download all " +
                            "chapters on library add\" is on, the server then downloads every chapter of every " +
                            "entry, which can take a lot of disk space and time.\n\nKeep the app open until it " +
                            "finishes. Entries that fail stay as they are, and running this again retries them.",
                    )
                    .setPositiveButton("Move") { _, _ -> AkatsukiLibraryMove.start() }
                    .setNegativeButton(android.R.string.cancel) { _, _ ->
                        preference.summary = AkatsukiLibraryMove.lastStatus ?: "$count entries can be moved"
                    }
                    .show()
            }
        }
        true
    }
    screen.addPreference(preference)
}
