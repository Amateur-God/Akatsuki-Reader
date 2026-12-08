package eu.kanade.tachiyomi.ui.manga

import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.nio.file.Files
import java.nio.file.Path

/**
 * Issue #153: the first snapshot must not show chapters the live pipeline would hide.
 *
 * Both the initial load and the pipeline collector are asserted here because the bug was a
 * missing call in exactly one of them; a behavioural test of the shared helper would pass even
 * if one path stopped using it.
 */
@Execution(ExecutionMode.CONCURRENT)
class MangaViewModelChapterVisibilityTest {

    @Test
    fun `initial snapshot applies the shared chapter visibility rules`() {
        val source = sourceFile().let(Files::readString)

        val initialLoad = source
            .substringAfter("val allChapters = if (isMergedSourceId", missingDelimiterValue = "")
            .substringBefore("// Show what we have earlier", missingDelimiterValue = "")

        initialLoad shouldContain "chaptersForDisplay("
        initialLoad shouldContain "mergeEnabled = libraryPreferences.smartScanlatorMerge().get()"
    }

    @Test
    fun `live pipeline emission applies the shared chapter visibility rules`() {
        val source = sourceFile().let(Files::readString)

        val pipelineCollection = source
            .substringAfter("detailsPipeline.details()", missingDelimiterValue = "")
            .substringBefore("detailsPipeline.rootRedirects", missingDelimiterValue = "")

        pipelineCollection shouldContain "chaptersForDisplay("
        pipelineCollection shouldContain "mergeEnabled = libraryPreferences.smartScanlatorMerge().get()"
    }

    @Test
    fun `initial snapshot keeps every chapter for the scanlator controls`() {
        val source = sourceFile().let(Files::readString)

        val initialState = source
            .substringAfter("// Show what we have earlier", missingDelimiterValue = "")
            .substringBefore("// Start observe tracking", missingDelimiterValue = "")

        initialState shouldContain "allChapters = allChapters,"
    }

    private fun sourceFile(): Path {
        val moduleRelative = Path.of("src/main/java/eu/kanade/tachiyomi/ui/manga/MangaViewModel.kt")
        if (Files.exists(moduleRelative)) return moduleRelative
        return Path.of("app/src/main/java/eu/kanade/tachiyomi/ui/manga/MangaViewModel.kt")
    }
}
