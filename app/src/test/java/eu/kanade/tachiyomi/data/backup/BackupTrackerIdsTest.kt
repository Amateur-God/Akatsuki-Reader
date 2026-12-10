package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.IOException

/**
 * The pre-restore/pre-write validation reads a backup one entry at a time and reduces each entry to
 * its tracker sync-ids. The whole point of that shape is that a library with custom covers never
 * materialises as a `List<BackupManga>` - the tracker check must stay bounded by the number of
 * trackers, not by the library.
 */
@Execution(ExecutionMode.CONCURRENT)
class BackupTrackerIdsTest {

    private fun entry(syncIds: List<Int>) = BackupManga(
        source = 1L,
        url = "/manga/${syncIds.hashCode()}",
        title = "entry",
        tracking = syncIds.map { BackupTracking(syncId = it) },
    )

    @Test
    fun `collects the distinct sync ids of every entry`() = runTest {
        val entries = flow {
            emit(entry(listOf(1, 2)))
            emit(entry(listOf(2, 3)))
            emit(entry(emptyList()))
            emit(entry(listOf(1)))
        }

        entries.collectTrackerSyncIds() shouldBe setOf(1, 2, 3)
    }

    @Test
    fun `an empty backup reports no sync ids`() = runTest {
        flow<BackupManga> { }.collectTrackerSyncIds() shouldBe emptySet()
    }

    @Test
    fun `a failure while walking the entries is not swallowed`() = runTest {
        val entries = flow {
            emit(entry(listOf(7)))
            throw IOException("cover unreadable")
        }

        shouldThrow<IOException> { entries.collectTrackerSyncIds() }
    }
}
