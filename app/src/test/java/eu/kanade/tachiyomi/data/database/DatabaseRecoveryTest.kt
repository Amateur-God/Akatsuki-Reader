package eu.kanade.tachiyomi.data.database

import android.content.Context
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.File
import java.nio.file.Path

@Execution(ExecutionMode.CONCURRENT)
class DatabaseRecoveryTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `approval records intent without touching live files and next open restores safely`() {
        val root = tempDir.toFile()
        val backupDir = File(root, "database_backup").apply { mkdirs() }
        File(backupDir, "tachiyomi-1.db").writeText("older")
        File(backupDir, "tachiyomi-2.db").writeText("restored snapshot")
        val database = File(root, "tachiyomi.db").apply { writeText("current live data") }
        val wal = File(root, "tachiyomi.db-wal").apply { writeText("uncommitted session") }
        val shm = File(root, "tachiyomi.db-shm").apply { writeText("shared memory") }
        val context = context(database)

        requestDatabaseRestore(context, database.name) shouldBe true

        // The user has approved, but the running process still owns every original file.
        database.readText() shouldBe "current live data"
        wal.isFile shouldBe true
        shm.isFile shouldBe true

        restoreRequestedDatabase(context, database.name) shouldBe true

        database.readText() shouldBe "restored snapshot"
        wal.exists() shouldBe false
        shm.exists() shouldBe false
        root.listFiles().orEmpty().any { it.name.startsWith("tachiyomi.db.corrupt-") } shouldBe true
        root.listFiles().orEmpty().none { it.name.startsWith("database_restore.pending") } shouldBe true
    }

    @Test
    fun `no pending request leaves the database and sidecars alone`() {
        val root = tempDir.toFile()
        val database = File(root, "tachiyomi.db").apply { writeText("live") }
        val wal = File(root, "tachiyomi.db-wal").apply { writeText("wal") }
        val context = context(database)

        restoreRequestedDatabase(context, database.name) shouldBe false

        database.readText() shouldBe "live"
        wal.isFile shouldBe true
    }

    @Test
    fun `restore cannot be requested without a usable backup`() {
        val database = File(tempDir.toFile(), "tachiyomi.db").apply { writeText("live") }

        requestDatabaseRestore(context(database), database.name) shouldBe false

        database.readText() shouldBe "live"
    }

    @Test
    fun `path traversal in a pending marker is refused`() {
        val root = tempDir.toFile()
        val database = File(root, "tachiyomi.db").apply { writeText("live") }
        val context = context(database)
        File(root, "database_restore.pending.tachiyomi.db").writeText("../outside.db")

        restoreRequestedDatabase(context, database.name) shouldBe false

        database.readText() shouldBe "live"
    }

    private fun context(database: File): Context = mockk {
        every { filesDir } returns database.parentFile
        every { cacheDir } returns database.parentFile
        every { getDatabasePath(database.name) } returns database
    }
}
