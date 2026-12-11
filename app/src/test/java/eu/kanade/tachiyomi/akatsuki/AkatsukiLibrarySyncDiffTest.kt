package eu.kanade.tachiyomi.akatsuki

import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.Entry
import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.Key
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga

class AkatsukiLibrarySyncDiffTest {

    private fun entry(url: String, categories: Set<String> = emptySet(), read: Long = 0, id: Long = url.hashCode().toLong()) =
        Key(1L, url) to Entry(Manga.create().copy(id = id, source = 1L, url = url), categories, read)

    @Test
    fun `first snapshot adds everything and nothing else`() {
        val current = mapOf(entry("/a"), entry("/b"))
        val diff = AkatsukiLibrarySync.diff(null, current)
        diff.added.map { it.manga.url }.toSet() shouldBe setOf("/a", "/b")
        diff.removed.shouldBeEmpty()
        diff.categoriesChanged.shouldBeEmpty()
        // Read state is never pushed on start, so it cannot overwrite the server.
        diff.readChanged.shouldBeEmpty()
        diff.addedWithReads.shouldBeEmpty()
    }

    @Test
    fun `manga added later with chapters read also sends its reads`() {
        val before = mapOf(entry("/a"))
        val current = mapOf(entry("/a"), entry("/b", read = 4), entry("/c"))
        val diff = AkatsukiLibrarySync.diff(before, current)
        diff.addedWithReads.map { it.manga.url } shouldBe listOf("/b")
    }

    @Test
    fun `moved manga send their reads even on the first snapshot`() {
        val current = mapOf(entry("/a", id = 1), entry("/b", id = 2))
        AkatsukiLibrarySync.diff(null, current, pendingReads = setOf(2)).addedWithReads.map { it.manga.url } shouldBe
            listOf("/b")
        AkatsukiLibrarySync.diff(current, current, pendingReads = setOf(1)).addedWithReads.map { it.manga.url } shouldBe
            listOf("/a")
    }

    @Test
    fun `changes are classified`() {
        val before = mapOf(entry("/a", setOf("Reading")), entry("/b"), entry("/c", read = 2))
        val current = mapOf(entry("/a", setOf("Done")), entry("/c", read = 3), entry("/d"))
        val diff = AkatsukiLibrarySync.diff(before, current)
        diff.added.map { it.manga.url } shouldBe listOf("/d")
        diff.removed.map { it.manga.url } shouldBe listOf("/b")
        diff.categoriesChanged.map { it.manga.url } shouldBe listOf("/a")
        diff.readChanged.map { it.manga.url } shouldBe listOf("/c")
    }

    @Test
    fun `identical snapshots produce no work`() {
        val snapshot = mapOf(entry("/a", setOf("X"), 1))
        val diff = AkatsukiLibrarySync.diff(snapshot, snapshot)
        (diff.added + diff.removed + diff.categoriesChanged + diff.readChanged).shouldBeEmpty()
    }
}
