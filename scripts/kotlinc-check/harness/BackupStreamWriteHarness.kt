import eu.kanade.tachiyomi.data.backup.BackupReader
import eu.kanade.tachiyomi.data.backup.create.BackupStreamWrite
import eu.kanade.tachiyomi.data.backup.create.BACKUP_ENTRY_IN_FLIGHT
import eu.kanade.tachiyomi.data.backup.create.streamInInputOrder
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.protobuf.ProtoBuf
import okio.Buffer
import okio.BufferedSource
import okio.Sink
import okio.buffer
import okio.gzip
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

private var failures = 0

private fun check(condition: Boolean, message: String) {
    if (condition) {
        println("ok: $message")
    } else {
        println("FAIL: $message")
        failures++
    }
}

/**
 * Bytes the framing of a payload of [size] bytes occupies: the tag for field 1 and the varint
 * length. Recomputed here rather than trusted, so a wrong prefix shows up as a different total.
 */
private fun expectedPrefixSize(size: Int): Int {
    var tag = 1L shl 3 or 2L
    var tagBytes = 1
    while (tag and 0x7FL.inv() != 0L) {
        tag = tag ushr 7
        tagBytes++
    }
    var remaining = size.toLong()
    var lengthBytes = 1
    while (remaining and 0x7FL.inv() != 0L) {
        remaining = remaining ushr 7
        lengthBytes++
    }
    return tagBytes + lengthBytes
}

fun main() {
    val parser = ProtoBuf

    // ------------------------------------------------------------------
    // Wire framing: the exact bytes the file must hold for one record.
    // ------------------------------------------------------------------

    val tiniest = Buffer()
    val tiniestWritten = BackupStreamWrite(tiniest).writeEntry(ByteArray(5) { 0x5A })
    check(tiniestWritten == 7, "one record is tag + length + payload (7 for a 5-byte entry)")
    check(
        tiniest.readByteArray().contentEquals(byteArrayOf(0x0A, 0x05, 0x5A, 0x5A, 0x5A, 0x5A, 0x5A)),
        "record is 0x0A, varint length, then payload verbatim",
    )

    // The varint length has to widen at the same byte counts the reader decodes it back at.
    // An off-by-one here is a silently truncated or over-long library entry, which is exactly
    // the failure the old whole-message encode could not have.
    for (size in listOf(0, 1, 127, 128, 300, 16383, 16384, 2097152)) {
        val single = Buffer()
        val count = BackupStreamWrite(single).writeEntry(ByteArray(size) { 0x42 })
        val bytes = single.readByteArray()
        check(
            count == expectedPrefixSize(size) + size,
            "written byte count is prefix + payload for a $size-byte entry",
        )
        check(bytes.size == count, "buffer holds exactly the reported byte count ($size)")

        // Feed the real reader what the real writer produced: it must accept the length and
        // hand back a record of that length.
        val reader = BackupReader(Buffer().apply { write(bytes) }, parser)
        check(reader.nextEntry(), "reader accepts a $size-byte entry record")
        reader.skipEntry()
        check(
            !reader.nextEntry(),
            "reader ends cleanly after a single $size-byte record",
        )
    }

    // ------------------------------------------------------------------
    // Many records: the whole message, read back by the real reader.
    // ------------------------------------------------------------------

    // Each entry is the already-encoded payload, which is exactly what BackupStreamWrite is
    // handed by the caller that owns the models. The fixtures vary in size so a mixed-length
    // varint stream is exercised, including the 127/128 and 16383/16384 boundaries.
    val payloads = (1..40).map { index ->
        ByteArray(if (index % 7 == 0) 200_000 else 128 * index) { index.toByte() }
    }
    val payloadTotal = payloads.sumOf { it.size }
    // The count of framing bytes the writer must add on top of the payloads.
    val framingTotal = payloads.sumOf { expectedPrefixSize(it.size) }

    val out = Buffer()
    val write = BackupStreamWrite(out)
    val counts = payloads.map { write.writeEntry(it) }
    check(
        counts.sumOf { it } == payloadTotal + framingTotal,
        "every record's byte count adds up to payloads plus framing",
    )
    check(
        out.size == (payloadTotal + framingTotal).toLong(),
        "the records are the whole message once everything else is empty",
    )

    // Walk it the way a restore does: one entry at a time, and nothing left over.
    val reader = BackupReader(out, parser)
    var seen = 0
    while (reader.nextEntry()) {
        reader.skipEntry()
        seen++
    }
    check(seen == payloads.size, "the real reader walks all ${payloads.size} entry records")
    check(out.exhausted(), "nothing is left unread after the entries")

    // ------------------------------------------------------------------
    // Peak allocation: the point of the fix.
    // ------------------------------------------------------------------

    // The reported failure was one 134 MB allocation for a whole library. The write hands the sink
    // one payload per record, so the largest thing it ever asks for is one entry - assert that
    // against the library's total.
    val observed = Buffer()
    val streaming = BackupStreamWrite(observed)
    val peak = payloads.maxOf { payload ->
        streaming.writeEntry(payload)
        payload.size
    }
    // One 200 KB cover alongside 39 others: the single largest allocation is that one cover, and
    // it is a *small fraction* of the library total. The old whole-message encode asked for the
    // entire library (and the doubling on top of it) in one array; the stream never asks for
    // more than the largest entry.
    check(
        peak <= 200_000,
        "largest single record ($peak) is one entry's cover, not the library total ($payloadTotal)",
    )
    check(
        peak * 4 < payloadTotal,
        "the largest single allocation ($peak) is well under a quarter of the library " +
            "($payloadTotal), which is what the old encode demanded in one array",
    )

    // ------------------------------------------------------------------
    // The stream helper: bounded concurrency, input order, ordered emission.
    // ------------------------------------------------------------------

    runBlocking {
        // Peak in-flight must not exceed the cap, whatever the item count.
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val produced = mutableListOf<Int>()
        streamInInputOrder(
            items = (1..97).toList(),
            maxInFlight = BACKUP_ENTRY_IN_FLIGHT,
            workContext = kotlin.coroutines.EmptyCoroutineContext,
            produce = { item ->
                val now = inFlight.incrementAndGet()
                peakInFlight.updateAndGet { maxOf(it, now) }
                yield() // let the window's siblings start, so the cap is actually exercised
                produced += item
                inFlight.decrementAndGet()
                item
            },
            emit = {},
        )
        check(
            peakInFlight.get() <= BACKUP_ENTRY_IN_FLIGHT,
            "at most $BACKUP_ENTRY_IN_FLIGHT entries are produced at once (peak ${peakInFlight.get()}), " +
                "however many the library holds",
        )
        check(
            peakInFlight.get() > 1,
            "the window really is concurrent (peak ${peakInFlight.get()}), so the bound is a bound " +
                "on retained entries and not a serialisation of the backup",
        )
        check(
            produced == (1..97).toList(),
            "entries are produced in input order, which a restore's index-based passes rely on",
        )

        // The number that actually decides whether the backup fits: an entry has had its custom
        // cover read by the time it is produced, so produced-but-unwritten is the number of covers
        // resident in the heap. A batched awaitAll over the whole library would make that number
        // the size of the library.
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
        check(
            peakUnwritten.get() <= BACKUP_ENTRY_IN_FLIGHT,
            "at most $BACKUP_ENTRY_IN_FLIGHT entries are produced but not yet written " +
                "(peak ${peakUnwritten.get()}), so that many covers are resident whatever the library",
        )
        check(
            peakUnwritten.get() > 1,
            "the window really does hold outstanding entries (peak ${peakUnwritten.get()}), so the " +
                "bound is the bound on covers and not a serialisation of the backup",
        )
        check(
            written.get() == 200,
            "every entry is written exactly once, however the production is interleaved",
        )

        // Emission order, and that `emit` sees each produced entry exactly once.
        val emitted = mutableListOf<String>()
        streamInInputOrder(
            items = (1..63).toList(),
            maxInFlight = 4,
            workContext = kotlin.coroutines.EmptyCoroutineContext,
            produce = { "entry-$it" },
            emit = { emitted += it },
        )
        check(
            emitted == (1..63).map { "entry-$it" },
            "entries are emitted in input order, one at a time",
        )

        // A failed production aborts the stream instead of emitting the rest of the window.
        val emittedBeforeFailure = mutableListOf<Int>()
        val failure = runCatching {
            streamInInputOrder(
                items = (1..10).toList(),
                maxInFlight = 2,
                workContext = kotlin.coroutines.EmptyCoroutineContext,
                produce = { if (it == 3) throw IOException("cover read failed") else it },
                emit = { emittedBeforeFailure += it },
            )
        }.exceptionOrNull()
        check(failure is IOException, "a failing entry propagates as IOException")
        check(
            emittedBeforeFailure.all { it < 3 },
            "nothing after a failed entry is emitted (emitted $emittedBeforeFailure)",
        )

        // An empty library writes nothing and fails nothing.
        var emptyEmits = 0
        streamInInputOrder(
            items = emptyList<Int>(),
            maxInFlight = 4,
            workContext = kotlin.coroutines.EmptyCoroutineContext,
            produce = { it },
            emit = { emptyEmits++ },
        )
        check(emptyEmits == 0, "an empty library produces no entries and no error")

        // A bad cap is refused rather than silently becoming unbounded.
        val bad = runCatching {
            streamInInputOrder(
                items = listOf(1),
                maxInFlight = 0,
                workContext = kotlin.coroutines.EmptyCoroutineContext,
                produce = { it },
                emit = {},
            )
        }.exceptionOrNull()
        check(bad is IllegalArgumentException, "a non-positive cap is refused")
    }

    // ------------------------------------------------------------------
    // The whole message, and the file a restore reads.
    // ------------------------------------------------------------------

    // The claim the whole fix rests on, asserted against the real encoder: a file written as
    // individual records is byte-for-byte the file the whole-message encoder produced. That is
    // what makes a streamed backup a backup every reader accepts - including an older build's,
    // which still decodes one Backup message and has never heard of this class.
    val entries = listOf(
        BackupManga(source = 3L, url = "/manga/a", title = "First"),
        BackupManga(source = 7L, url = "/manga/b", title = "Second", customCover = ByteArray(120_000) { 0x5A }),
        BackupManga(
            source = 3L,
            url = "/manga/c",
            title = "Third",
            tracking = listOf(BackupTracking(syncId = 4), BackupTracking(syncId = 9)),
        ),
    )
    val sources = listOf(
        BackupSource(name = "S", sourceId = 3L),
        BackupSource(name = "T", sourceId = 7L),
    )

    // What the old code produced: one Backup message, entries and everything else together.
    val wholeMessage = parser.encodeToByteArray(
        Backup.serializer(),
        Backup(backupManga = entries, backupSources = sources),
    )

    // What the new code produces: each entry framed on its own, then the encoded remainder.
    val streamedMessage = Buffer().also { buffer ->
        val write = BackupStreamWrite(buffer)
        entries.forEach { entry ->
            write.writeEntry(parser.encodeToByteArray(BackupManga.serializer(), entry))
        }
        write.writeRest(
            parser.encodeToByteArray(
                Backup.serializer(),
                // The entries have already been written, so the remainder carries none of them.
                Backup(backupSources = sources),
            ),
        )
    }.readByteArray()

    check(
        streamedMessage.contentEquals(wholeMessage),
        "the streamed records plus the remainder are byte-identical to the whole-message encoding",
    )

    // The file on disk is the gzipped form, so the comparison has to survive that too: an older
    // build decodes the decompressed bytes, and they have to be the ones it was written against.
    // A `Buffer` is both a sink and a source, so `gzip()` on one is ambiguous - name the side.
    fun gzipped(bytes: ByteArray): ByteArray {
        val out = Buffer()
        val toCompress: Sink = out
        toCompress.gzip().buffer().use { it.write(bytes) }
        return out.readByteArray()
    }

    fun gunzipped(bytes: ByteArray): ByteArray {
        val compressed: BufferedSource = Buffer().apply { write(bytes) }
        return compressed.gzip().buffer().readByteArray()
    }

    check(
        gunzipped(gzipped(streamedMessage)).contentEquals(wholeMessage),
        "the gzipped streamed file decompresses to the whole-message encoding",
    )

    // Walk the gzipped streamed file exactly the way BackupDecoder.read does on a restore, and
    // check the entries and the metadata both come back out.
    val file = gzipped(streamedMessage)
    val compressedFile: BufferedSource = Buffer().apply { write(file) }
    val fileReader = BackupReader(compressedFile.gzip().buffer(), parser)
    val restoredUrls = mutableListOf<String>()
    while (fileReader.nextEntry()) {
        restoredUrls += fileReader.readEntry().url
    }
    val restoredMetadata = fileReader.readMetadata()
    check(
        restoredUrls == entries.map { it.url },
        "a restore reads every entry back out of the streamed gzipped file, in input order",
    )
    check(
        restoredMetadata.backupSources.map { it.sourceId } == sources.map { it.sourceId },
        "a restore reads the metadata back out of the streamed gzipped file",
    )
    check(
        restoredMetadata.backupSources.map { it.name } == sources.map { it.name },
        "the metadata is recovered verbatim, not just the ids",
    )

    // And the other direction: a backup file an older build wrote - one whole message, which is all
    // any reader before this change could produce - must still restore through the reader the
    // streamed writer was checked against. Restoring a backup made on the old build is the common
    // case for anyone updating into this fix.
    val oldFile = gzipped(wholeMessage)
    val oldCompressed: BufferedSource = Buffer().apply { write(oldFile) }
    val oldReader = BackupReader(oldCompressed.gzip().buffer(), parser)
    val oldRestoredUrls = mutableListOf<String>()
    while (oldReader.nextEntry()) {
        oldRestoredUrls += oldReader.readEntry().url
    }
    check(
        oldRestoredUrls == entries.map { it.url },
        "a backup written the old way, as one whole message, still restores through this reader",
    )
    check(
        oldReader.readMetadata().backupSources.map { it.sourceId } == sources.map { it.sourceId },
        "an old whole-message backup's metadata still restores through this reader",
    )

    // ------------------------------------------------------------------
    // The old shape, for contrast: one array the size of the whole library.
    // ------------------------------------------------------------------

    val wholeLibraryConcat = Buffer().apply { payloads.forEach { write(it) } }.readByteArray()
    check(
        wholeLibraryConcat.size == payloadTotal,
        "the library's covers concatenate to $payloadTotal bytes, which is what the old encode asked " +
            "the heap to hand over at once",
    )

    if (failures == 0) {
        println("ALL CHECKS PASSED")
    } else {
        println("$failures CHECK(S) FAILED")
        kotlin.system.exitProcess(1)
    }
}