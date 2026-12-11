package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NovelTypographyCssTest {

    @Test
    fun `table cells do not inherit prose paragraph spacing`() {
        val css = NovelTypographyCss.stylesheet(NovelTypography(paragraphSpacing = 1.2f))

        css shouldContain "table p, table div, table blockquote, table li, table dd, table section, table article"
        css shouldContain "margin-bottom: 0 !important;"
        css.indexOf("table p, table div") shouldBeGreaterThan css.indexOf("margin-bottom: var(--kmk-para)")
    }

    @Test
    fun `custom CSS keeps ownership of table margins`() {
        val css = NovelTypographyCss.stylesheet(
            NovelTypography(paragraphSpacing = 1.2f),
            customCssActive = true,
        )

        css.contains("margin-bottom: var(--kmk-para)") shouldBe false
        css.contains("table p, table div") shouldBe false
    }

    @Test
    fun `table cells keep reader typography`() {
        val css = NovelTypographyCss.stylesheet(NovelTypography(fontSizePt = 20, lineSpacing = 1.6f))

        css.contains("td, th").shouldBeTrue()
        css.contains("line-height: var(--kmk-line) !important;").shouldBeTrue()
    }

    @Test
    fun `unbroken prose and preformatted text wrap inside the column`() {
        val css = NovelTypographyCss.stylesheet(NovelTypography())

        css shouldContain "overflow-wrap: anywhere !important;"
        css shouldContain "pre { white-space: pre-wrap !important; }"
        css.contains("word-break: break-word") shouldBe false
    }

    @Test
    fun `overflow protection survives custom CSS mode`() {
        val css = NovelTypographyCss.stylesheet(NovelTypography(), customCssActive = true)

        css shouldContain "overflow-wrap: anywhere !important;"
        css shouldContain "pre { white-space: pre-wrap !important; }"
    }
}
