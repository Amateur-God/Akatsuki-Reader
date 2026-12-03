package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NovelProgressTest {

    @Test
    fun `document progress covers the whole spine`() {
        NovelProgress.documentPercent(NovelProgress.Position(0, 0, 1000), 4) shouldBe 0
        NovelProgress.documentPercent(NovelProgress.Position(1, 500, 1000), 4) shouldBe 38
        NovelProgress.documentPercent(NovelProgress.Position(2, 0, 1000), 4) shouldBe 50
        NovelProgress.documentPercent(NovelProgress.Position(3, 1000, 1000), 4) shouldBe 100
    }

    @Test
    fun `document progress uses the fraction within the active document`() {
        NovelProgress.documentPercent(NovelProgress.Position(1, 0, 1000), 4) shouldBe 25
        NovelProgress.documentPercent(NovelProgress.Position(1, 250, 1000), 4) shouldBe 31
        NovelProgress.documentPercent(NovelProgress.Position(1, 750, 1000), 4) shouldBe 44
        NovelProgress.documentPercent(NovelProgress.Position(1, 1000, 1000), 4) shouldBe 50
    }

    @Test
    fun `document progress clamps positions and empty inputs`() {
        NovelProgress.documentPercent(NovelProgress.Position(99, 0, 1000), 4) shouldBe 100
        NovelProgress.documentPercent(NovelProgress.Position(-1, 0, 1000), 4) shouldBe 0
        NovelProgress.documentPercent(NovelProgress.Position(1, 5000, 1000), 4) shouldBe 50
        NovelProgress.documentPercent(NovelProgress.Position(0, 0, 0), 0) shouldBe 0
        NovelProgress.documentPercent(NovelProgress.Position(0, 0, 0), -1) shouldBe 0
    }

    @Test
    fun `character weighting requires a complete positive length index`() {
        NovelProgress.hasCompleteCharacterWeights(emptyList()) shouldBe false
        NovelProgress.hasCompleteCharacterWeights(listOf(0, 1000)) shouldBe false
        NovelProgress.hasCompleteCharacterWeights(listOf(1000, 0)) shouldBe false
        NovelProgress.hasCompleteCharacterWeights(listOf(-1, 1000)) shouldBe false
        NovelProgress.hasCompleteCharacterWeights(listOf(1000, 2000)) shouldBe true
    }

    @Test
    fun `character progress remains length weighted when lengths are complete`() {
        val lengths = listOf(1000, 2000, 1000)

        NovelProgress.chapterPercent(NovelProgress.Position(0, 500, 1000), lengths) shouldBe 13
        NovelProgress.chapterPercent(NovelProgress.Position(1, 2000, 2000), lengths) shouldBe 75
        NovelProgress.chapterPercent(NovelProgress.Position(2, 1000, 1000), lengths) shouldBe 100
    }
}
