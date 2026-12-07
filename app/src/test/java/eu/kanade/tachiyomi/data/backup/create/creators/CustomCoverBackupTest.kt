package eu.kanade.tachiyomi.data.backup.create.creators

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.File
import java.io.IOException

@Execution(ExecutionMode.CONCURRENT)
class CustomCoverBackupTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `missing custom cover means no custom cover not a failed backup`() {
        readCustomCoverForBackup(File(tempDir, "missing"), mangaId = 1) shouldBe null
    }

    @Test
    fun `directory named like a cover means no custom cover file`() {
        val directory = File(tempDir, "cover").apply { mkdirs() }

        readCustomCoverForBackup(directory, mangaId = 1) shouldBe null
    }

    @Test
    fun `existing custom cover bytes are copied verbatim including binary zeroes`() {
        val bytes = byteArrayOf(0, 1, 2, 3, 0, -1, 127, -128)
        val cover = File(tempDir, "cover.jpg").apply { writeBytes(bytes) }

        readCustomCoverForBackup(cover, mangaId = 42)!!.toList() shouldBe bytes.toList()
    }

    @Test
    fun `empty custom cover cannot silently disappear from a successful backup`() {
        val cover = File(tempDir, "empty.jpg").apply { createNewFile() }

        val error = shouldThrow<IOException> { readCustomCoverForBackup(cover, mangaId = 42) }
        error.message shouldBe "Custom cover for manga 42 is empty; backup was not created"
    }

    @Test
    fun `unreadable custom cover read failure is wrapped with series identity not silently omitted`() {
        val cover = File(tempDir, "broken.jpg").apply { writeBytes(byteArrayOf(1)) }
        val cause = IOException("simulated read failure")

        val error = shouldThrow<IOException> {
            readCustomCoverForBackup(cover, mangaId = 42) { throw cause }
        }
        error.message shouldBe "Failed to read custom cover for manga 42"
        error.cause shouldBe cause
    }
}
