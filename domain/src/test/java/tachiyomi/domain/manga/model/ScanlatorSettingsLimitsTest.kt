package tachiyomi.domain.manga.model

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// AK -->
class ScanlatorSettingsLimitsTest {

    @Test
    fun `a list within the limits restores as it is`() {
        listOf("B", "A", "C").limitedForRestore(3) shouldBe listOf("B", "A", "C")
    }

    @Test
    fun `blank, overlong and repeated entries are dropped, keeping the order`() {
        val overlong = "x".repeat(ScanlatorSettingsLimits.MAX_ENTRY_LENGTH + 1)
        val longest = "y".repeat(ScanlatorSettingsLimits.MAX_ENTRY_LENGTH)

        listOf("B", " ", overlong, "A", "B", longest, "").limitedForRestore(10) shouldBe listOf("B", "A", longest)
    }

    @Test
    fun `a list over the limit keeps its first entries`() {
        val huge = List(ScanlatorSettingsLimits.MAX_BLACKLIST_ENTRIES + 5) { "$it" }

        val restored = huge.limitedForRestore(ScanlatorSettingsLimits.MAX_BLACKLIST_ENTRIES)

        restored.size shouldBe ScanlatorSettingsLimits.MAX_BLACKLIST_ENTRIES
        restored.last() shouldBe "${ScanlatorSettingsLimits.MAX_BLACKLIST_ENTRIES - 1}"
    }
}
// AK <--
