package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.File

@Execution(ExecutionMode.CONCURRENT)
class NovelIncognitoPositionTest {
    @Test
    fun `the independent EPUB position write is blocked before its preference mutation`() {
        val source = generateSequence(File(".").absoluteFile) { it.parentFile }
            .map { it.resolve("app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/novel/NovelWebViewer.kt") }
            .firstOrNull(File::exists)
            ?.readText()
            ?: error("Could not locate NovelWebViewer.kt")
        val persist = source.substringAfter("private fun persistPosition").substringBefore("private fun readAhead")
        val guard = "if (!shouldPersistReadingPosition(activity.viewModel.incognitoMode)) return"

        persist shouldContain guard
        persist shouldContain "novelPrefs.setPosition"
        (persist.indexOf(guard) < persist.indexOf("novelPrefs.setPosition")) shouldBe true
    }
}
