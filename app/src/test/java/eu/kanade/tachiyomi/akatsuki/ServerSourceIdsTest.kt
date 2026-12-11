package eu.kanade.tachiyomi.akatsuki

import exh.source.KOMGA_SOURCE_ID
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Browse puts exactly these ids under "Akatsuki Server". */
class ServerSourceIdsTest {

    @Test
    fun `server sources and the built-in server source are grouped`() {
        val ids = serverSourceIds(listOf("1998944621602463790"))
        ids shouldContain AKATSUKI_SERVER_SOURCE_ID
        ids shouldContain 6528449349668293102L
        ids.size shouldBe 2
    }

    @Test
    fun `app sources are not`() {
        val ids = serverSourceIds(listOf("1998944621602463790"))
        // The app's built-in Komga source and an installed extension keep their language group.
        ids shouldNotContain KOMGA_SOURCE_ID
        ids shouldNotContain 1998944621602463790L
    }
}
