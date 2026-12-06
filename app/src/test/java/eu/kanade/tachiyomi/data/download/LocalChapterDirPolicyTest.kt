package eu.kanade.tachiyomi.data.download

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class LocalChapterDirPolicyTest {

    @Test
    fun `local root path survives a missing title-derived manga directory`() {
        localChapterDirNames(
            chapterUrl = "actual-manga-folder/chapter.cbz",
            preferredMangaDirFound = false,
        ) shouldBe LocalChapterDirNames("actual-manga-folder", "chapter.cbz")
    }

    @Test
    fun `title-derived directory path uses the same url identity`() {
        localChapterDirNames(
            chapterUrl = "actual-manga-folder/chapter.cbz",
            preferredMangaDirFound = true,
        ) shouldBe LocalChapterDirNames("actual-manga-folder", "chapter.cbz")
    }

    @Test
    fun `directory chapter keeps its nested relative path`() {
        localChapterDirNames(
            chapterUrl = "manga/volume/pages",
            preferredMangaDirFound = false,
        ) shouldBe LocalChapterDirNames("manga", "volume/pages")
    }

    @Test
    fun `malformed local url has no file to delete`() {
        localChapterDirNames("chapter-without-parent", preferredMangaDirFound = false) shouldBe null
    }
}
