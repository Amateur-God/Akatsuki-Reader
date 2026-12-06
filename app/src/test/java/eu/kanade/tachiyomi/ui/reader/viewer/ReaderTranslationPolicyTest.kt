package eu.kanade.tachiyomi.ui.reader.viewer

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class ReaderTranslationPolicyTest {

    @Test
    fun `MTL runs in paged modes`() {
        mtlAllowedForMode(isContinuous = false).shouldBeTrue()
    }

    @Test
    fun `MTL does not run in continuous modes`() {
        mtlAllowedForMode(isContinuous = true).shouldBeFalse()
    }

    @Test
    fun `MTL blocks automatic continuous reader selection`() {
        shouldAutoResolveReaderType(
            autoWebtoonEnabled = true,
            mtlEnabled = true,
            candidateIsContinuous = true,
        ).shouldBeFalse()
    }

    @Test
    fun `MTL preserves automatic paged reader selection`() {
        shouldAutoResolveReaderType(
            autoWebtoonEnabled = true,
            mtlEnabled = true,
            candidateIsContinuous = false,
        ).shouldBeTrue()
    }

    @Test
    fun `automatic continuous selection still works without MTL`() {
        shouldAutoResolveReaderType(
            autoWebtoonEnabled = true,
            mtlEnabled = false,
            candidateIsContinuous = true,
        ).shouldBeTrue()
    }

    @Test
    fun `disabled automatic selection stays disabled`() {
        shouldAutoResolveReaderType(
            autoWebtoonEnabled = false,
            mtlEnabled = false,
            candidateIsContinuous = true,
        ).shouldBeFalse()
    }
}
