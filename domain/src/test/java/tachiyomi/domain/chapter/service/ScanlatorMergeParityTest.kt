package tachiyomi.domain.chapter.service

import io.kotest.matchers.shouldBe
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.domain.chapter.model.Chapter

// AK -->
/**
 * scanlator-merge-parity.json: for each case, the chapters the list shows with the smart merge on, and the counts the
 * library and history badges are stored with ([countVisibleChapters], kept in series_counts by RefreshSeriesCounts).
 */
@Execution(ExecutionMode.CONCURRENT)
class ScanlatorMergeParityTest {

    @Serializable
    private data class Fixture(val cases: List<Case>)

    @Serializable
    private data class Case(
        val name: String,
        val chapters: List<FixtureChapter>,
        val priority: List<String> = emptyList(),
        val blacklist: List<String> = emptyList(),
        val rangeRules: List<String> = emptyList(),
        val visible: List<Long>,
        val counts: List<Int>,
    )

    @Serializable
    private data class FixtureChapter(
        val id: Long,
        val number: Double,
        val scanlator: String?,
        val read: Boolean = false,
        val bookmark: Boolean = false,
        val url: String? = null,
    )

    private val cases = Json { ignoreUnknownKeys = true }
        .decodeFromString<Fixture>(
            javaClass.classLoader!!.getResource("scanlator-merge-parity.json")!!.readText(),
        )
        .cases

    @TestFactory
    fun `the list and its counts match each case`() = cases.map { case ->
        DynamicTest.dynamicTest(case.name) {
            val chapters = case.chapters.map {
                Chapter.create().copy(
                    id = it.id,
                    chapterNumber = it.number,
                    scanlator = it.scanlator,
                    read = it.read,
                    bookmark = it.bookmark,
                    url = it.url ?: "/c${it.id}",
                )
            }

            val visible = chapters.applyScanlatorVisibility(
                priority = case.priority,
                blacklistedChapters = case.blacklist,
                rangeRules = case.rangeRules,
                mergeEnabled = true,
            )

            visible.map { it.id }.sorted() shouldBe case.visible.sorted()
            val (total, read, bookmarked, bookmarkedRead) = case.counts
            chapters.countVisibleChapters(
                priority = case.priority,
                blacklistedChapters = case.blacklist,
                rangeRules = case.rangeRules,
                mergeEnabled = true,
            ) shouldBe ChapterCounts(total.toLong(), read.toLong(), bookmarked.toLong(), bookmarkedRead.toLong())
        }
    }
}
// AK <--
