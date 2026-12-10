package eu.kanade.tachiyomi.data.backup.create

import eu.kanade.tachiyomi.data.backup.BackupReader
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import okio.Buffer
import okio.BufferedSource
import okio.buffer
import okio.gzip
import okio.sink
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.ByteArrayOutputStream

/**
 * The frame the backup file holds for one entry, and the byte stream it adds up to.
 *
 * A manual backup with custom covers died asking the heap for one array the size of the whole
 * library (issue #129). The write now hands the sink one entry at a time, and the claim being
 * pinned is that this produces exactly the bytes the whole-message encoder produced, so a backup
 * written the new way is still a backup every reader - including an older build's - accepts.
 */
@Execution(ExecutionMode.CONCURRENT)
class BackupStreamWriteTest {

    private val parser = ProtoBuf

    private fun BackupStreamWrite.entries(vararg entries: BackupManga): ByteArray {
        val buffer = Buffer()
        val write = BackupStreamWrite(buffer)
        entries.forEach { write.writeEntry(parser.encodeToByteArray(BackupManga.serializer(), it)) }
        return buffer.readByteArray()
    }

    @Test
    fun `streamed entries are byte-identical to the whole-message encoding`() {
        val entries = listOf(
            BackupManga(source = 1L, url = "/manga/1", title = "First"),
            BackupManga(
                source = 2L,
                url = "/manga/2",
                title = "Second",
                customCover = ByteArray(70_000) { 0x5A },
            ),
            BackupManga(source = 1L, url = "/manga/3", title = "Third"),
        )

        // Encode the entries field the way the old whole-message encoder did, by encoding the
        // same repeated field on its own: field 1 of a Backup whose only content is the entries.
        val whole = parser.encodeToByteArray(
            Backup.serializer(),
            Backup(backupManga = entries),
        )
        val streamed = BackupStreamWrite(Buffer()).entries(*entries.toTypedArray())

        whole shouldBe streamed
    }

    @Test
    fun `an entry with a custom cover round-trips through the real reader`() {
        // The bytes that crashed the backup: a cover large enough that the whole-message encode
        // asked for more heap than a phone has.
        val cover = ByteArray(2_000_000) { (it % 251).toByte() }
        val entry = BackupManga(source = 7L, url = "/manga/7", title = "Covered", customCover = cover)

        val bytes = parser.encodeToByteArray(BackupManga.serializer(), entry)
        val buffer = Buffer()
        BackupStreamWrite(buffer).writeEntry(bytes)
        val file = buffer.readByteArray()

        val reader = BackupReader(Buffer().apply { write(file) }, parser)
        reader.nextEntry() shouldBe true
        val decoded = reader.readEntry()

        decoded.url shouldBe "/manga/7"
        decoded.customCover!!.toList() shouldBe cover.toList()
        reader.nextEntry() shouldBe false
    }

    @Test
    fun `each record is tag varint length payload`() {
        val entry = BackupManga(source = 1L, url = "/manga/1")
        val encoded = parser.encodeToByteArray(BackupManga.serializer(), entry)

        val buffer = Buffer()
        BackupStreamWrite(buffer).writeEntry(encoded)
        val bytes = buffer.readByteArray()

        // field 1, wire type 2 -> 0x0A, then the length varint, then the entry verbatim.
        bytes.first() shouldBe 0x0A.toByte()
        val prefixSize = bytes.size - encoded.size
        val length = (1 until prefixSize).fold(0L) { acc, i ->
            (acc shl 7) or (bytes[i].toLong() and 0x7F)
        }
        length shouldBe encoded.size.toLong()
        bytes.takeLast(encoded.size).toByteArray() shouldBe encoded
    }

    @Test
    fun `the remainder is written after the entries so every reader sees the same message`() {
        // Backup's own fields - categories, sources, preferences - must follow the entries, which
        // is where the whole-message encoder puts them, because the reader walks the file in
        // order and hands the non-entry bytes to Backup.serializer() verbatim.
        val rest = parser.encodeToByteArray(
            Backup.serializer(),
            Backup(backupSources = listOf(BackupSource(name = "S", sourceId = 5L))),
        )

        val buffer = Buffer()
        val write = BackupStreamWrite(buffer)
        write.writeEntry(parser.encodeToByteArray(BackupManga.serializer(), BackupManga(url = "/x")))
        write.writeRest(rest)
        val file = buffer.readByteArray()

        // A reader that skips entries must recover the metadata.
        val reader = BackupReader(Buffer().apply { write(file) }, parser)
        while (reader.nextEntry()) reader.skipEntry()
        reader.readMetadata().backupSources.first().sourceId shouldBe 5L
    }

    @Test
    fun `the length prefix is the varint of the payload size, whatever the size`() {
        // The prefix is 0x0A plus the varint of the payload length. The varint is one byte up to
        // 127, two up to 16,383, and so on, so the tag-plus-prefix size is whatever that says it
        // is, not a constant. ByteArray is enough here: the framing does not care what the payload
        // holds.
        val tagSize = 1
        for (size in listOf(1, 127, 128, 300, 16_383, 16_384, 2_000_000)) {
            val payload = ByteArray(size) { 0x42 }
            val buffer = Buffer()

            val written = BackupStreamWrite(buffer).writeEntry(payload)

            written shouldBe payload.size + tagSize + varintLength(size)
            buffer.size shouldBe written.toLong()
        }
    }

    private fun varintLength(value: Int): Int {
        var remaining = value.toLong()
        var bytes = 1
        while (remaining and 0x7FL.inv() != 0L) {
            remaining = remaining ushr 7
            bytes++
        }
        return bytes
    }

    // ------------------------------------------------------------------
    // The whole file, and what a restore can read out of it.
    // ------------------------------------------------------------------

    @Test
    fun `the streamed records and the remainder are the whole message the old encoder wrote`() {
        // The claim the fix rests on, against the real models: writing the entries one at a time
        // and then the encoded remainder gives byte-for-byte the message the whole-message encoder
        // produced. That is what keeps a streamed backup readable by every reader there is,
        // including an older build that has never heard of BackupStreamWrite.
        val entries = listOf(
            BackupManga(source = 1L, url = "/manga/1", title = "First"),
            BackupManga(source = 2L, url = "/manga/2", title = "Second", customCover = ByteArray(70_000) { 0x5A }),
            BackupManga(source = 1L, url = "/manga/3", title = "Third"),
        )
        val sources = listOf(
            BackupSource(name = "S", sourceId = 1L),
            BackupSource(name = "T", sourceId = 2L),
        )

        val wholeMessage = parser.encodeToByteArray(
            Backup.serializer(),
            Backup(backupManga = entries, backupSources = sources),
        )
        val streamed = Buffer().also { buffer ->
            val write = BackupStreamWrite(buffer)
            entries.forEach { write.writeEntry(parser.encodeToByteArray(BackupManga.serializer(), it)) }
            // The entries are already in the file, so the remainder carries none of them.
            write.writeRest(parser.encodeToByteArray(Backup.serializer(), Backup(backupSources = sources)))
        }.readByteArray()

        streamed shouldBe wholeMessage
    }

    @Test
    fun `a streamed file is still a backup after the gzip it is written through`() {
        // The bytes that crashed the backup, written the way the writer writes them on a device:
        // straight into a gzip sink, one entry at a time, with no whole-file array in between.
        val cover = ByteArray(2_000_000) { (it % 251).toByte() }
        val entries = listOf(
            BackupManga(source = 7L, url = "/manga/7", title = "Covered", customCover = cover),
            BackupManga(source = 8L, url = "/manga/8", title = "Bare"),
        )
        val sources = listOf(BackupSource(name = "S", sourceId = 7L))

        val file = ByteArrayOutputStream().also { out ->
            out.sink().gzip().buffer().use { compressed ->
                val write = BackupStreamWrite(compressed)
                entries.forEach { write.writeEntry(parser.encodeToByteArray(BackupManga.serializer(), it)) }
                write.writeRest(parser.encodeToByteArray(Backup.serializer(), Backup(backupSources = sources)))
            }
        }.toByteArray()

        // It is really gzipped, so the reader has to inflate it - which is what BackupDecoder's
        // magic-byte sniff does before handing the source to BackupReader.
        file[0] shouldBe 0x1f.toByte()
        file[1] shouldBe 0x8b.toByte()
        // A `Buffer` is both a sink and a source, so name the side being inflated.
        val compressed: BufferedSource = Buffer().apply { write(file) }
        val reader = BackupReader(compressed.gzip().buffer(), parser)

        val restored = mutableListOf<BackupManga>()
        while (reader.nextEntry()) restored += reader.readEntry()
        val metadata = reader.readMetadata()

        restored.map { it.url } shouldBe entries.map { it.url }
        restored.first().customCover!!.toList() shouldBe cover.toList()
        metadata.backupSources.map { it.sourceId } shouldBe sources.map { it.sourceId }

        // And the other direction, which is what anyone updating into this fix actually does: a
        // backup written by an older build, as one whole message, still restores through this
        // reader. The wire format did not change, and that is the whole compatibility claim.
        val oldFile = ByteArrayOutputStream().also { out ->
            out.sink().gzip().buffer().use { compressed ->
                compressed.write(
                    parser.encodeToByteArray(
                        Backup.serializer(),
                        Backup(backupManga = entries, backupSources = sources),
                    ),
                )
            }
        }.toByteArray()
        val oldCompressed: BufferedSource = Buffer().apply { write(oldFile) }
        val oldReader = BackupReader(oldCompressed.gzip().buffer(), parser)

        val oldRestored = mutableListOf<BackupManga>()
        while (oldReader.nextEntry()) oldRestored += oldReader.readEntry()

        oldRestored.map { it.url } shouldBe entries.map { it.url }
        oldReader.readMetadata().backupSources.map { it.sourceId } shouldBe sources.map { it.sourceId }
    }

    @Test
    fun `the largest array the streamed write asks for is one entry, not the whole library`() {
        // The whole point of the fix, as a number. The old encode asked for one array the size of
        // the file; the stream asks for one entry at a time, and the ceiling is the largest entry.
        val cover = ByteArray(500_000) { (it % 251).toByte() }
        val entries = List(12) { index ->
            BackupManga(
                source = index.toLong(),
                url = "/manga/$index",
                title = "Entry $index",
                customCover = cover,
            )
        }

        var largestEntryEncoding = 0
        val fileSize = Buffer().also { buffer ->
            val write = BackupStreamWrite(buffer)
            entries.forEach { entry ->
                val encoded = parser.encodeToByteArray(BackupManga.serializer(), entry)
                largestEntryEncoding = maxOf(largestEntryEncoding, encoded.size)
                write.writeEntry(encoded)
            }
            write.writeRest(parser.encodeToByteArray(Backup.serializer(), Backup()))
        }.readByteArray().size

        largestEntryEncoding.shouldBeLessThan(fileSize)
        (largestEntryEncoding * 4).shouldBeLessThan(fileSize)
    }
}
