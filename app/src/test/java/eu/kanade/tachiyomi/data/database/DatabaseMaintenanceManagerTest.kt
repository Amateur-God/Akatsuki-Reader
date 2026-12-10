package eu.kanade.tachiyomi.data.database

import android.content.Context
import app.cash.sqldelight.Query
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.File
import java.nio.file.Path

/**
 * The startup maintenance pass must never open its own SQLite connection: doing so while the
 * app's driver owns the WAL `-shm` file fails with SQLITE_IOERR_SHMOPEN (POSIX EBADF). These
 * assert the two halves of that fix - the pragma answers are read through the supplied driver,
 * and their values are interpreted the way the startup/export flows expect.
 */
@Execution(ExecutionMode.CONCURRENT)
class DatabaseMaintenanceManagerTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `quick check ok is healthy`() {
        integrityResultOf("ok") shouldBe IntegrityResult.OK
    }

    @Test
    fun `quick check is matched case insensitively`() {
        integrityResultOf("OK") shouldBe IntegrityResult.OK
        integrityResultOf("Ok") shouldBe IntegrityResult.OK
    }

    @Test
    fun `a refused quick check is a failed probe, not corruption`() {
        // null means the pragma never ran (the driver threw), so there is nothing to recover from.
        integrityResultOf(null) shouldBe IntegrityResult.FAILED
    }

    @Test
    fun `any other verdict means the database is corrupt`() {
        integrityResultOf("*** in database main ***\nPage 42 is never used") shouldBe IntegrityResult.CORRUPT
        integrityResultOf("") shouldBe IntegrityResult.CORRUPT
    }

    @Test
    fun `vacuum path is a quoted SQLite literal`() {
        vacuumIntoSql("/data/user/0/app/files/backup.db") shouldBe
            "VACUUM INTO '/data/user/0/app/files/backup.db'"
        vacuumIntoSql("/tmp/reader's backup.db") shouldContain "'/tmp/reader''s backup.db'"
    }

    @Test
    fun `an empty vacuum path is rejected`() {
        (runCatching { vacuumIntoSql("") }.exceptionOrNull() is IllegalArgumentException) shouldBe true
    }

    @Test
    fun `scalar query reads the first column of the first row`() {
        val driver = FakeDriver(rows = listOf(listOf("ok")))

        driver.queryScalar("PRAGMA quick_check(1)") shouldBe "ok"
        driver.queries.single() shouldBe "PRAGMA quick_check(1)"
        driver.parameterCounts.single() shouldBe 0
    }

    @Test
    fun `scalar query returns the first row only`() {
        val driver = FakeDriver(rows = listOf(listOf("first"), listOf("second")))

        driver.queryScalar("PRAGMA quick_check(1)") shouldBe "first"
    }

    @Test
    fun `scalar query returns null when the pragma produced no row`() {
        val driver = FakeDriver(rows = emptyList())

        driver.queryScalar("PRAGMA quick_check(1)") shouldBe null
    }

    @Test
    fun `the deferred query result is evaluated, not just built`() {
        // A QueryResult that is never read never executes; the row counter proves it ran.
        val driver = FakeDriver(rows = listOf(listOf("ok")))

        driver.queryScalar("PRAGMA wal_checkpoint(TRUNCATE)")

        driver.executed shouldBe 1
    }

    @Test
    fun `rolling backup is a VACUUM snapshot rather than a live file copy`() = runTest {
        val root = tempDir.toFile()
        val database = File(root, "tachiyomi.db").apply { writeText("live bytes") }
        val driver = FakeDriver(rows = listOf(listOf("ok")))
        driver.onQuery = { sql ->
            if (sql.startsWith("VACUUM INTO")) {
                val path = sql.substringAfter("VACUUM INTO '").substringBeforeLast("'")
                File(path).writeText("sqlite snapshot")
            }
        }
        val manager = DatabaseMaintenanceManager(context(database), driver)

        manager.performStartupMaintenance()

        val backups = File(root, "database_backup").listFiles().orEmpty().filter { it.name.endsWith(".db") }
        backups.size shouldBe 1
        backups.single().readText() shouldBe "sqlite snapshot"
        database.readText() shouldBe "live bytes"
        driver.queries.any { it.startsWith("VACUUM INTO") } shouldBe true
    }

    @Test
    fun `export snapshot is a separate VACUUM file`() = runTest {
        val database = File(tempDir.toFile(), "tachiyomi.db").apply { writeText("live bytes") }
        val driver = FakeDriver(rows = listOf(listOf("ok")))
        driver.onQuery = { sql ->
            if (sql.startsWith("VACUUM INTO")) {
                val path = sql.substringAfter("VACUUM INTO '").substringBeforeLast("'")
                File(path).writeText("export snapshot")
            }
        }
        val manager = DatabaseMaintenanceManager(context(database), driver)

        val snapshot = manager.prepareSnapshot()

        snapshot?.readText() shouldBe "export snapshot"
        (snapshot != database) shouldBe true
        database.readText() shouldBe "live bytes"
    }

    private fun context(database: File): Context = mockk {
        every { filesDir } returns database.parentFile
        every { cacheDir } returns database.parentFile
        every { getDatabasePath(database.name) } returns database
    }

    private class FakeDriver(private val rows: List<List<String?>>) : SqlDriver {
        val queries = mutableListOf<String>()
        val parameterCounts = mutableListOf<Int>()
        var executed = 0
        var onQuery: (String) -> Unit = {}

        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> {
            queries += sql
            parameterCounts += parameters
            onQuery(sql)
            val result = mapper(FakeCursor(rows))
            executed += 1
            return result
        }

        override fun execute(
            identifier: Int?,
            sql: String,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<Long> = QueryResult.Value(0L)

        override fun newTransaction(): QueryResult<Transacter.Transaction> =
            QueryResult.Value(UnsupportedTransaction)

        override fun currentTransaction(): Transacter.Transaction? = null

        override fun addListener(vararg queryKeys: String, listener: Query.Listener) = Unit

        override fun removeListener(vararg queryKeys: String, listener: Query.Listener) = Unit

        override fun notifyListeners(vararg queryKeys: String) = Unit

        override fun close() = Unit
    }

    private class FakeCursor(private val rows: List<List<String?>>) : SqlCursor {
        private var index = -1

        override fun next(): QueryResult<Boolean> = QueryResult.Value(++index < rows.size)

        override fun getString(index: Int): String? = rows[this.index][index]

        override fun getLong(index: Int): Long? = null

        override fun getBytes(index: Int): ByteArray? = null

        override fun getDouble(index: Int): Double? = null

        override fun getBoolean(index: Int): Boolean? = null
    }

    private object UnsupportedTransaction : Transacter.Transaction() {
        override val enclosingTransaction: Transacter.Transaction?
            get() = null

        override fun endTransaction(successful: Boolean): QueryResult<Unit> = QueryResult.Value(Unit)
    }
}
