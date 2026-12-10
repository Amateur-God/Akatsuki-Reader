package eu.kanade.tachiyomi.ui.browse.source.globalsearch

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class GlobalSearchRequestTest {
    private val source = mockk<Source> {
        every { getFilterList() } returns FilterList(emptyList())
    }

    @Test
    fun `an unresponsive source times out instead of loading forever`() = runTest {
        coEvery { source.getSearchManga(any(), any(), any()) } coAnswers { awaitCancellation() }

        // The outer guard keeps the old, deadline-free implementation from hanging this test.
        val outcome = withTimeoutOrNull(2_000) {
            runCatching { requestGlobalSearchPage(source, "query", timeoutMs = 50) }.exceptionOrNull()
        }

        outcome.shouldBeInstanceOf<TimeoutCancellationException>()
    }

    @Test
    fun `a responsive source returns its page`() = runTest {
        val expected = MangasPage(emptyList(), hasNextPage = false)
        coEvery { source.getSearchManga(any(), any(), any()) } returns expected

        requestGlobalSearchPage(source, "query") shouldBe expected
    }
}
