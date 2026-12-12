package eu.kanade.tachiyomi.ui.reader.viewer

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * Issue #168: the reader used to ask the entry's tags whether a series was a long strip, so every
 * strip that no tag mentions opened in the paged reader. The page itself is the better evidence.
 */
@Execution(ExecutionMode.CONCURRENT)
class AutoWebtoonPolicyTest {

    @Test
    fun `an ordinary page is not a strip`() {
        AutoWebtoonPolicy.isLongStrip(width = 1200, height = 1700).shouldBeFalse()
    }

    @Test
    fun `a double page is not a strip`() {
        AutoWebtoonPolicy.isLongStrip(width = 1700, height = 1200).shouldBeFalse()
    }

    @Test
    fun `a page just under the threshold is not a strip`() {
        AutoWebtoonPolicy.isLongStrip(width = 1000, height = 2499).shouldBeFalse()
    }

    @Test
    fun `a page at the threshold is a strip`() {
        AutoWebtoonPolicy.isLongStrip(width = 1000, height = 2500).shouldBeTrue()
    }

    @Test
    fun `a tall strip is a strip`() {
        AutoWebtoonPolicy.isLongStrip(width = 800, height = 4000).shouldBeTrue()
    }

    @Test
    fun `a very tall strip is a strip`() {
        AutoWebtoonPolicy.isLongStrip(width = 800, height = 12000).shouldBeTrue()
    }

    @Test
    fun `an unmeasured page is not a strip`() {
        AutoWebtoonPolicy.isLongStrip(width = 0, height = 0).shouldBeFalse()
    }

    @Test
    fun `a page with no width is not a strip`() {
        AutoWebtoonPolicy.isLongStrip(width = 0, height = 4000).shouldBeFalse()
    }

    @Test
    fun `a page with no height is not a strip`() {
        AutoWebtoonPolicy.isLongStrip(width = 800, height = 0).shouldBeFalse()
    }

    @Test
    fun `a negative size is not a strip`() {
        AutoWebtoonPolicy.isLongStrip(width = -800, height = 4000).shouldBeFalse()
    }

    /**
     * The reading mode the reader opens in.
     *
     * The flag values are persisted preferences, so they are fixed: 1 = left to right,
     * 2 = right to left, 4 = webtoon, 5 = continuous vertical.
     */
    @Test
    fun `a measured strip opens in the webtoon viewer`() {
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = true,
            taggedMode = null,
            webtoonMode = WEBTOON,
            continuousModes = CONTINUOUS_MODES,
            mtlEnabled = false,
            fallback = RTL,
        ).shouldBe(WEBTOON)
    }

    @Test
    fun `a measured strip outranks a tag that asks for a pager`() {
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = true,
            taggedMode = RTL,
            webtoonMode = WEBTOON,
            continuousModes = CONTINUOUS_MODES,
            mtlEnabled = false,
            fallback = RTL,
        ).shouldBe(WEBTOON)
    }

    @Test
    fun `a tagged strip opens in the webtoon viewer`() {
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = false,
            taggedMode = WEBTOON,
            webtoonMode = WEBTOON,
            continuousModes = CONTINUOUS_MODES,
            mtlEnabled = false,
            fallback = RTL,
        ).shouldBe(WEBTOON)
    }

    @Test
    fun `a tag that asks for a pager is honoured`() {
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = false,
            taggedMode = RTL,
            webtoonMode = WEBTOON,
            continuousModes = CONTINUOUS_MODES,
            mtlEnabled = false,
            fallback = LTR,
        ).shouldBe(RTL)
    }

    @Test
    fun `a measured strip yields to the translation overlay`() {
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = true,
            taggedMode = null,
            webtoonMode = WEBTOON,
            continuousModes = CONTINUOUS_MODES,
            mtlEnabled = true,
            fallback = RTL,
        ).shouldBe(RTL)
    }

    @Test
    fun `a tagged strip yields to the translation overlay`() {
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = false,
            taggedMode = WEBTOON,
            webtoonMode = WEBTOON,
            continuousModes = CONTINUOUS_MODES,
            mtlEnabled = true,
            fallback = RTL,
        ).shouldBe(RTL)
    }

    @Test
    fun `a paged tag survives the translation overlay`() {
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = false,
            taggedMode = LTR,
            webtoonMode = WEBTOON,
            continuousModes = CONTINUOUS_MODES,
            mtlEnabled = true,
            fallback = RTL,
        ).shouldBe(LTR)
    }

    @Test
    fun `an unmeasured, untagged manga falls back`() {
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = false,
            taggedMode = null,
            webtoonMode = WEBTOON,
            continuousModes = CONTINUOUS_MODES,
            mtlEnabled = false,
            fallback = RTL,
        ).shouldBe(RTL)
    }

    private companion object {
        const val LTR = 1
        const val RTL = 2
        const val WEBTOON = 4
        const val CONTINUOUS_VERTICAL = 5

        val CONTINUOUS_MODES = setOf(WEBTOON, CONTINUOUS_VERTICAL)
    }
}
