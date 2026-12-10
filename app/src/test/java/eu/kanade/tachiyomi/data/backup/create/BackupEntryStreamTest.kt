package eu.kanade.tachiyomi.data.backup.create

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * The bounded, input-ordered stream that replaced "map every manga to async and await the whole
 * list".
 *
 * A backup builds its entries asynchronously, and `awaitAll` over the whole list kept every result
 * for the duration of the build - which for a library with custom covers meant holding every cover
 * in the heap beside the encoded file. That was the heap pressure that killed a manual backup with
 * covers (issue #129). These pin the two properties the fix rests on: the bound really bounds, and
 * the order does not drift.
 */
@Execution(ExecutionMode.CONCURRENT)
class BackupEntryStreamTest {

    @Test
    fun `at most the cap entries are alive at once`() = runTest {
        val inFlight = AtomicInteger(0)
        val peak = AtomicInteger(0)

        streamInInputOrder(
            items = (1..100).toList(),
            maxInFlight = BACKUP_ENTRY_IN_FLIGHT,
            workContext = kotlin.coroutines.EmptyCoroutineContext,
            produce = { item ->
                val now = inFlight.incrementAndGet()
                peak.updateAndGet { maxOf(it, now) }
                yield()
                inFlight.decrementAndGet()
                item
            },
            emit = {},
        )

        peak.get() shouldBe BACKUP_ENTRY_IN_FLIGHT
        inFlight.get() shouldBe 0
    }

    @Test
    fun `entries are produced in input order`() = runTest {
        val produced = mutableListOf<Int>()

        streamInInputOrder(
            items = (1..37).toList(),
            maxInFlight = 4,
            workContext = kotlin.coroutines.EmptyCoroutineContext,
            produce = { it },
            emit = { produced += it },
        )

        produced shouldContainExactly (1..37).toList()
    }

    @Test
    fun `at most the cap entries are produced but not yet written`() = runTest {
        // The bound that actually matters for a backup with custom covers: an entry has had its
        // cover read by the time it is produced, so the number produced-but-unwritten is the number
        // of covers resident in the heap. A batched awaitAll over the whole library would make that
        // number the library.
        val started = AtomicInteger(0)
        val written = AtomicInteger(0)
        val peakUnwritten = AtomicInteger(0)

        streamInInputOrder(
            items = (1..200).toList(),
            maxInFlight = BACKUP_ENTRY_IN_FLIGHT,
            workContext = kotlin.coroutines.EmptyCoroutineContext,
            produce = { item ->
                peakUnwritten.updateAndGet { maxOf(it, started.incrementAndGet() - written.get()) }
                yield()
                item
            },
            emit = { written.incrementAndGet() },
        )

        peakUnwritten.get() shouldBe BACKUP_ENTRY_IN_FLIGHT
        written.get() shouldBe 200
    }

    @Test
    fun `every produced entry is written exactly once`() = runTest {
        val produced = mutableListOf<Int>()
        val written = mutableListOf<Int>()

        streamInInputOrder(
            items = (1..61).toList(),
            maxInFlight = 5,
            workContext = kotlin.coroutines.EmptyCoroutineContext,
            produce = {
                produced += it
                it
            },
            emit = { written += it },
        )

        produced shouldContainExactly written
        written.distinct().size shouldBe 61
    }

    @Test
    fun `a slow entry delays only the entries after it`() = runTest {
        // Entry 2 is gated on a deferred that only completes later in the test; entries 1 and 3
        // are ready immediately. A batched awaitAll would hold entry 1 hostage to entry 2 and write
        // nothing until the gate opened, which is the failure mode this stream exists to avoid: a
        // slow cover must not defer the write of every entry behind it.
        val gate = CompletableDeferred<Unit>()
        val emitted = mutableListOf<Int>()

        val job = launch {
            streamInInputOrder(
                items = listOf(1, 2, 3),
                maxInFlight = 2,
                workContext = kotlin.coroutines.EmptyCoroutineContext,
                produce = { item ->
                    if (item == 2) {
                        gate.await()
                    }
                    item
                },
                emit = { emitted += it },
            )
        }

        // Run everything pending at this point in virtual time: entry 1 is produced and written,
        // entry 2 has started but is parked on the gate.
        runCurrent()
        emitted shouldContainExactly listOf(1)

        gate.complete(Unit)
        job.join()
        emitted shouldContainExactly listOf(1, 2, 3)
    }

    @Test
    fun `a failing entry stops the stream`() = runTest {
        val emitted = mutableListOf<Int>()
        val error = runCatching {
            streamInInputOrder(
                items = (1..20).toList(),
                maxInFlight = 3,
                workContext = kotlin.coroutines.EmptyCoroutineContext,
                produce = { if (it == 5) throw IOException("cover unreadable") else it },
                emit = { emitted += it },
            )
        }.exceptionOrNull()

        error.shouldBeInstanceOf<IOException>()
        error.message shouldBe "cover unreadable"
        emitted.all { it < 5 } shouldBe true
    }

    @Test
    fun `an empty library produces and emits nothing`() = runTest {
        var produced = 0
        var emitted = 0

        streamInInputOrder(
            items = emptyList<Int>(),
            maxInFlight = 4,
            workContext = kotlin.coroutines.EmptyCoroutineContext,
            produce = {
                produced++
                it
            },
            emit = { emitted++ },
        )

        produced shouldBe 0
        emitted shouldBe 0
    }

    @Test
    fun `a non-positive cap is refused rather than silently unbounded`() = runTest {
        val error = runCatching {
            streamInInputOrder(
                items = listOf(1),
                maxInFlight = 0,
                workContext = kotlin.coroutines.EmptyCoroutineContext,
                produce = { it },
                emit = {},
            )
        }.exceptionOrNull()

        error.shouldBeInstanceOf<IllegalArgumentException>()
    }

    @Test
    fun `a cap larger than the library still emits every entry`() = runTest {
        val emitted = mutableListOf<Int>()

        streamInInputOrder(
            items = (1..5).toList(),
            maxInFlight = 64,
            workContext = kotlin.coroutines.EmptyCoroutineContext,
            produce = { it },
            emit = { emitted += it },
        )

        emitted shouldContainExactly (1..5).toList()
    }
}
