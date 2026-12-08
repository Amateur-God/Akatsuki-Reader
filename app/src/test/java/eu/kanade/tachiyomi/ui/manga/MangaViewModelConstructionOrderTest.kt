package eu.kanade.tachiyomi.ui.manga

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.nio.file.Files
import java.nio.file.Path

@Execution(ExecutionMode.CONCURRENT)
class MangaViewModelConstructionOrderTest {

    @Test
    fun `related manga controller is initialized before asynchronous screen initialization`() {
        val source = sourceFile().let(Files::readString)

        val controller = source.indexOf("private val relatedMangaController")
        val firstInit = source.indexOf("\n    init {")

        (controller >= 0) shouldBe true
        (firstInit >= 0) shouldBe true
        (controller < firstInit) shouldBe true
    }

    private fun sourceFile(): Path {
        val moduleRelative = Path.of("src/main/java/eu/kanade/tachiyomi/ui/manga/MangaViewModel.kt")
        if (Files.exists(moduleRelative)) return moduleRelative
        return Path.of("app/src/main/java/eu/kanade/tachiyomi/ui/manga/MangaViewModel.kt")
    }
}
