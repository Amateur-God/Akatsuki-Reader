package eu.kanade.tachiyomi.akatsuki

import android.content.Context

/**
 * Akatsuki fork entry point, called once from App.onCreate.
 *
 * Everything Akatsuki lives in this package; upstream files only carry one-line hooks (marked `// Akatsuki`)
 * so the fork rebases cleanly onto new Hyoukan releases.
 */
object Akatsuki {
    fun init(context: Context) {
        AkatsukiChallenge.init(context)
        AkatsukiSources.start()
        AkatsukiLibrarySync.start()
        AkatsukiChallenge.startPolling()
    }
}
