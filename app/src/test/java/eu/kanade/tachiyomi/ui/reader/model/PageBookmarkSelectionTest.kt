package eu.kanade.tachiyomi.ui.reader.model

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class PageBookmarkSelectionTest {

    @Test
    fun `adding a page bookmark bookmarks its chapter`() {
        PageBookmarkSelection.chapterBookmarkAfterPageToggle(
            chapterBookmarked = false,
            pageBookmarkAdded = true,
        ) shouldBe true
    }

    @Test
    fun `removing a page bookmark keeps a chapter bookmark`() {
        PageBookmarkSelection.chapterBookmarkAfterPageToggle(
            chapterBookmarked = true,
            pageBookmarkAdded = false,
        ) shouldBe true
    }

    @Test
    fun `removing a page bookmark never invents one`() {
        PageBookmarkSelection.chapterBookmarkAfterPageToggle(
            chapterBookmarked = false,
            pageBookmarkAdded = false,
        ) shouldBe false
    }
}
