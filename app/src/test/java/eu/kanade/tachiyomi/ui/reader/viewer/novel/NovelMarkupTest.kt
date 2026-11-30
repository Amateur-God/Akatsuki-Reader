package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NovelMarkupTest {

    private val imagesOn = NovelMarkup.Settings(showImages = true, plainCleanup = NovelPlainText.Cleanup())
    private val imagesOff = imagesOn.copy(showImages = false)

    @Test
    fun `image visibility changes the markup in both directions`() {
        val source = "<p>Before<img src='plate.jpg'>After</p>"

        NovelMarkup.of(source, plainText = false, settings = imagesOn) shouldBe source
        NovelMarkup.of(source, plainText = false, settings = imagesOff) shouldBe "<p>BeforeAfter</p>"
        NovelMarkup.cacheSuffix(plainText = false, settings = imagesOn) shouldBe "-images-1"
        NovelMarkup.cacheSuffix(plainText = false, settings = imagesOff) shouldBe "-images-0"
    }

    @Test
    fun `plain cleanup belongs to the same build and cache identity`() {
        val settings = imagesOn.copy(
            plainCleanup = NovelPlainText.Cleanup(trimBlankLines = false, trimSpaces = false, smartParagraphs = true),
        )

        NovelMarkup.of("  one  \n  two  ", plainText = true, settings = settings) shouldBe "<p>  one  </p><p>  two  </p>"
        NovelMarkup.cacheSuffix(plainText = true, settings = settings).contains(settings.plainCleanup.cacheToken).shouldBeTrue()
        NovelMarkup.cacheSuffix(plainText = true, settings = settings).contains("images-1").shouldBeTrue()
        (NovelMarkup.cacheSuffix(plainText = true, settings = settings) == NovelMarkup.cacheSuffix(plainText = true, settings = imagesOn))
            .shouldBeFalse()
    }
}
