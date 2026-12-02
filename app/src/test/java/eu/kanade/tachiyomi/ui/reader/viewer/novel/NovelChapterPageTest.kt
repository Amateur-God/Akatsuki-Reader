package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NovelChapterPageTest {

    @Test
    fun `fraction covers first middle and last pages`() {
        NovelChapterPage.fromFraction(0f, 11) shouldBe NovelChapterPage(1, 11)
        NovelChapterPage.fromFraction(0.1f, 11) shouldBe NovelChapterPage(2, 11)
        NovelChapterPage.fromFraction(0.5f, 11) shouldBe NovelChapterPage(6, 11)
        NovelChapterPage.fromFraction(1f, 11) shouldBe NovelChapterPage(11, 11)
    }

    @Test
    fun `fraction rounds to the nearest screen`() {
        NovelChapterPage.fromFraction(0.04f, 11) shouldBe NovelChapterPage(1, 11)
        NovelChapterPage.fromFraction(0.05f, 11) shouldBe NovelChapterPage(2, 11)
        NovelChapterPage.fromFraction(0.94f, 11) shouldBe NovelChapterPage(10, 11)
        NovelChapterPage.fromFraction(0.95f, 11) shouldBe NovelChapterPage(11, 11)
    }

    @Test
    fun `one page and invalid totals stay one of one`() {
        NovelChapterPage.fromFraction(0f, 1) shouldBe NovelChapterPage(1, 1)
        NovelChapterPage.fromFraction(1f, 1) shouldBe NovelChapterPage(1, 1)
        NovelChapterPage.fromFraction(0.5f, 0) shouldBe NovelChapterPage(1, 1)
        NovelChapterPage.fromFraction(0.5f, -4) shouldBe NovelChapterPage(1, 1)
    }

    @Test
    fun `fraction clamps outliers and non finite values`() {
        NovelChapterPage.fromFraction(-1f, 11) shouldBe NovelChapterPage(1, 11)
        NovelChapterPage.fromFraction(2f, 11) shouldBe NovelChapterPage(11, 11)
        NovelChapterPage.fromFraction(Float.NaN, 11) shouldBe NovelChapterPage(1, 11)
        NovelChapterPage.fromFraction(Float.NEGATIVE_INFINITY, 11) shouldBe NovelChapterPage(1, 11)
        NovelChapterPage.fromFraction(Float.POSITIVE_INFINITY, 11) shouldBe NovelChapterPage(11, 11)
    }

    @Test
    fun `continuous probe parses page geometry including exponents`() {
        NovelChapterPage.parseContinuous("""{"i":3,"f":0.2,"pf":0,"n":11}""") shouldBe
            NovelChapterPage(1, 11)
        NovelChapterPage.parseContinuous("""{"pf":0.5,"n":11}""") shouldBe NovelChapterPage(6, 11)
        NovelChapterPage.parseContinuous("""{"pf":1,"n":11}""") shouldBe NovelChapterPage(11, 11)
        NovelChapterPage.parseContinuous("""{"pf":5e-1,"n":11}""") shouldBe NovelChapterPage(6, 11)
    }

    @Test
    fun `continuous probe clamps its fraction`() {
        NovelChapterPage.parseContinuous("""{"pf":-0.5,"n":11}""") shouldBe NovelChapterPage(1, 11)
        NovelChapterPage.parseContinuous("""{"pf":1.5,"n":11}""") shouldBe NovelChapterPage(11, 11)
    }

    @Test
    fun `continuous probe rejects missing or malformed geometry`() {
        NovelChapterPage.parseContinuous(null) shouldBe null
        NovelChapterPage.parseContinuous("") shouldBe null
        NovelChapterPage.parseContinuous("null") shouldBe null
        NovelChapterPage.parseContinuous("garbage") shouldBe null
        NovelChapterPage.parseContinuous("""{"pf":0.5}""") shouldBe null
        NovelChapterPage.parseContinuous("""{"n":11}""") shouldBe null
        NovelChapterPage.parseContinuous("""{"pf":0.5,"n":0}""") shouldBe null
        NovelChapterPage.parseContinuous("""{"pf":null,"n":11}""") shouldBe null
        NovelChapterPage.parseContinuous("""{"pf":NaN,"n":11}""") shouldBe null
    }

    @Test
    fun `display text is one based current of total`() {
        NovelChapterPage(3, 11).toString() shouldBe "3/11"
    }
}
