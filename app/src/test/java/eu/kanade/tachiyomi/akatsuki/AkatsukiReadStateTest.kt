package eu.kanade.tachiyomi.akatsuki

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class AkatsukiReadStateTest {
    // url -> (read here, last modified here)
    private val app = mapOf(
        "/1" to (true to 100L),
        // read on the web UI earlier, never touched here
        "/2" to (false to 100L),
        // marked unread here after the last sync
        "/3" to (false to 500L),
        "/4" to (false to 100L),
    )

    @Test
    fun onlyFreshUnreadMarksGoToTheServer() {
        val server = mapOf("/1" to true, "/2" to true, "/3" to true, "/4" to false)
        AkatsukiLibrarySync.chaptersToUnread(app, server, since = 300L) shouldBe setOf("/3")
    }

    @Test
    fun serverReadsComeHereUnlessChangedHereSinceTheLastSync() {
        AkatsukiLibrarySync.chaptersToMarkRead(app, setOf("/1", "/2", "/3"), since = 300L) shouldBe setOf("/2")
    }
}
