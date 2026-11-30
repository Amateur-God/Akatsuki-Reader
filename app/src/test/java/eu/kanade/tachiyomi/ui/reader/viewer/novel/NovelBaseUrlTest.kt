package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NovelBaseUrlTest {

    @Test
    fun `absolute webnovel bases are accepted`() {
        NovelBaseUrl.webOrNull("https://example.test/books/one/chapter/2") shouldBe
            "https://example.test/books/one/chapter/2"
        NovelBaseUrl.webOrNull("http://example.test/chapter") shouldBe "http://example.test/chapter"
    }

    @Test
    fun `relative and non web bases are refused`() {
        NovelBaseUrl.webOrNull("OEBPS/Text/ch1.xhtml") shouldBe null
        NovelBaseUrl.webOrNull("file:///data/data/app/db") shouldBe null
        NovelBaseUrl.webOrNull("  ") shouldBe null
        NovelBaseUrl.webOrNull("https://example.test/\"") shouldBe null
    }
}
