package eu.kanade.tachiyomi.akatsuki

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

/**
 * App source ids are stored on every library entry, so the mapping from a server source id must never change.
 * The expected values are pinned from MD5("akatsuki/<id>"), first eight bytes big-endian, sign bit cleared.
 */
class AkatsukiSourceIdTest {

    @Test
    fun `ids are pinned`() {
        akatsukiSourceId("1998944621602463790") shouldBe 6528449349668293102L
        akatsukiSourceId("0") shouldBe 7112262666042277529L
    }

    @Test
    fun `ids are positive and distinct from the server source`() {
        listOf("0", "1", "1998944621602463790", "server").forEach { (akatsukiSourceId(it) >= 0) shouldBe true }
        akatsukiSourceId("server") shouldNotBe akatsukiSourceId("0")
    }
}
