package eu.kanade.tachiyomi.data.download

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class DownloadChapterDirSelectionTest {

    @Test
    fun `same named other series chapters are not selected while this series unique chapters are`() {
        chapterDirsToDelete(
            selected = listOf("shared-source/shared-name/ch1", "shared-source/shared-name/ch2"),
            protectedLocations = setOf("shared-source/shared-name/ch2", "shared-source/shared-name/ch3"),
        ) shouldBe listOf("shared-source/shared-name/ch1")
    }

    @Test
    fun `chapter also referenced by another series is never deleted`() {
        chapterDirsToDelete(
            selected = listOf("shared-source/shared-name/ch1"),
            protectedLocations = setOf("shared-source/shared-name/ch1"),
        ) shouldBe emptyList()
    }

    @Test
    fun `unrelated files and chapters for another source do not block selected chapters`() {
        chapterDirsToDelete(
            selected = listOf("source-a/shared-name/ch1"),
            protectedLocations = setOf(
                "source-a/shared-name/cover.jpg",
                "source-a/other-name/ch1",
                "source-b/shared-name/ch1",
            ),
        ) shouldBe listOf("source-a/shared-name/ch1")
    }

    @Test
    fun `duplicates are returned once and input order is retained`() {
        chapterDirsToDelete(
            selected = listOf("manga/ch2", "manga/ch1", "manga/ch2"),
            protectedLocations = emptySet(),
        ) shouldBe listOf("manga/ch2", "manga/ch1")
    }

    @Test
    fun `nothing selected leaves legitimate shared source files untouched`() {
        chapterDirsToDelete(
            selected = emptyList(),
            protectedLocations = setOf("manga/ch1", "manga/ch2"),
        ) shouldBe emptyList()
    }

    @Test
    fun `a deleted CBZ forgets the bare cache name as well as the on-disk one`() {
        chapterCacheNamesToForget(
            deletedDirNames = listOf("Chapter 1.cbz"),
            validNamesByChapter = listOf(listOf("Chapter 1", "Chapter 1.cbz")),
        ) shouldBe listOf("Chapter 1", "Chapter 1.cbz")
    }

    @Test
    fun `a deleted folder forgets every spelling of its chapter`() {
        chapterCacheNamesToForget(
            deletedDirNames = listOf("Chapter 2"),
            validNamesByChapter = listOf(listOf("Chapter 2", "Chapter 2.cbz")),
        ) shouldBe listOf("Chapter 2", "Chapter 2.cbz")
    }

    @Test
    fun `an unclaimed legacy directory is forgotten by its exact name and empty names are dropped`() {
        chapterCacheNamesToForget(
            deletedDirNames = listOf("legacy-name", ""),
            validNamesByChapter = listOf(listOf("Chapter 1", "Chapter 1.cbz")),
        ) shouldBe listOf("legacy-name")
    }

    @Test
    fun `the same chapter deleted under two spellings is returned once`() {
        chapterCacheNamesToForget(
            deletedDirNames = listOf("A.cbz", "A"),
            validNamesByChapter = listOf(listOf("A", "A.cbz")),
        ) shouldBe listOf("A", "A.cbz")
    }

    @Test
    fun `a deleted chapter also forgets its upscale siblings`() {
        cacheNamesToForgetAfterDelete(
            deletedDirNames = listOf("Chapter 1.cbz"),
            validNamesByChapter = listOf(listOf("Chapter 1", "Chapter 1.cbz")),
        ) shouldBe listOf(
            "Chapter 1",
            "Chapter 1.cbz",
            "Chapter 1_upscale_tmp",
            "Chapter 1_upscale_cbz_tmp",
            "Chapter 1_upscale_old",
            "Chapter 1.cbz_upscale_tmp",
            "Chapter 1.cbz_upscale_cbz_tmp",
            "Chapter 1.cbz_upscale_old",
        )
    }

    @Test
    fun `nothing deleted forgets nothing, artifacts included`() {
        cacheNamesToForgetAfterDelete(
            deletedDirNames = emptyList(),
            validNamesByChapter = listOf(listOf("Chapter 1", "Chapter 1.cbz")),
        ) shouldBe emptyList()
    }
}
