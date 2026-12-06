package tachiyomi.source.local.metadata

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class LocalChapterSortTest {

    private val naturalOrder: (String, String) -> Int = { first, second ->
        first.compareTo(second, ignoreCase = true)
    }

    private fun sorted(keys: List<LocalChapterSortKey>): List<LocalChapterSortKey> =
        keys.sortedWith { first, second -> compareLocalChapterSortKeys(first, second, naturalOrder) }

    @Test
    fun `unnumbered EPUBs sort by embedded author instead of filename`() {
        val zoe = LocalChapterSortKey(0f, fileName = "a.epub", author = "Zoe", title = "First")
        val aaron = LocalChapterSortKey(0f, fileName = "z.epub", author = "Aaron", title = "Second")

        sorted(listOf(zoe, aaron)).map { it.author } shouldBe listOf("Zoe", "Aaron")
    }

    @Test
    fun `embedded title breaks author ties before filename`() {
        val alpha = LocalChapterSortKey(0f, fileName = "z.epub", author = "Same", title = "Alpha")
        val zulu = LocalChapterSortKey(0f, fileName = "a.epub", author = "Same", title = "Zulu")

        sorted(listOf(alpha, zulu)).map { it.title } shouldBe listOf("Zulu", "Alpha")
    }

    @Test
    fun `volume number remains the primary order`() {
        val volumeTwo = LocalChapterSortKey(2f, fileName = "a.epub", author = "Aaron")
        val volumeTen = LocalChapterSortKey(10f, fileName = "z.epub", author = "Zoe")

        sorted(listOf(volumeTwo, volumeTen)).map { it.chapterNumber } shouldBe listOf(10f, 2f)
    }

    @Test
    fun `missing metadata retains filename fallback`() {
        val alpha = LocalChapterSortKey(0f, fileName = "Alpha")
        val zulu = LocalChapterSortKey(0f, fileName = "Zulu")

        sorted(listOf(alpha, zulu)).map { it.fileName } shouldBe listOf("Zulu", "Alpha")
    }

    @Test
    fun `authorless entries sort after entries with metadata`() {
        val authored = LocalChapterSortKey(0f, fileName = "z.epub", author = "Aaron")
        val untagged = LocalChapterSortKey(0f, fileName = "a.epub")

        sorted(listOf(untagged, authored)).map { it.author } shouldBe listOf("Aaron", null)
    }
}
