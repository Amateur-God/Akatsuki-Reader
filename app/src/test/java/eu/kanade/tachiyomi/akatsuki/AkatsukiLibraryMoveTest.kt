package eu.kanade.tachiyomi.akatsuki

import exh.source.EH_SOURCE_ID
import exh.source.KOMGA_SOURCE_ID
import exh.source.LN_SOURCE_SERIES
import exh.source.MERGED_SOURCE_ID
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class AkatsukiLibraryMoveTest {
    private val server = setOf(akatsukiSourceId("1998944621602463790"))

    @Test
    fun `extension sources are moved`() {
        AkatsukiLibraryMove.isMovable(1998944621602463790L, server) shouldBe true
        // E-Hentai keeps the extension's ids.
        AkatsukiLibraryMove.isMovable(EH_SOURCE_ID, server) shouldBe true
    }

    @Test
    fun `local, merged, komga and server sources stay`() {
        AkatsukiLibraryMove.isMovable(0L, server) shouldBe false
        AkatsukiLibraryMove.isMovable(MERGED_SOURCE_ID, server) shouldBe false
        AkatsukiLibraryMove.isMovable(KOMGA_SOURCE_ID, server) shouldBe false
        AkatsukiLibraryMove.isMovable(LN_SOURCE_SERIES + 1, server) shouldBe false
        AkatsukiLibraryMove.isMovable(AKATSUKI_SERVER_SOURCE_ID, server) shouldBe false
        AkatsukiLibraryMove.isMovable(server.single(), server) shouldBe false
    }
}
