package tachiyomi.domain.pagebookmark.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class PageBookmarkTest {

    @Test
    fun `a page bookmark keys on positive manga chapter and zero-based source page`() {
        val bookmark = PageBookmark(mangaId = 7, chapterId = 42, pageIndex = 0)
        bookmark.mangaId shouldBe 7L
        bookmark.chapterId shouldBe 42L
        bookmark.pageIndex shouldBe 0
    }

    @Test
    fun `invalid identities are rejected instead of colliding`() {
        shouldThrow<IllegalArgumentException> { PageBookmark(mangaId = 0, chapterId = 1, pageIndex = 0) }
        shouldThrow<IllegalArgumentException> { PageBookmark(mangaId = 1, chapterId = -1, pageIndex = 0) }
        shouldThrow<IllegalArgumentException> { PageBookmark(mangaId = 1, chapterId = 1, pageIndex = -1) }
    }
}
