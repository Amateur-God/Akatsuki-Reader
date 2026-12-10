package eu.kanade.tachiyomi.data.backup.create

import okio.BufferedSink

/**
 * `Backup.backupManga`. Every other field of the message follows the entries, so a streaming write
 * emits the records first and the encoded remainder last.
 */
internal const val MANGA_ENTRIES_FIELD_NUMBER: Int = 1

private const val WIRE_TYPE_LENGTH_DELIMITED = 2

/**
 * Writes a `Backup` as a stream of records instead of one encoded byte array.
 *
 * ### Why this exists
 *
 * `BackupCreator` used to do `ProtoBuf.encodeToByteArray(Backup.serializer(), backup)` and then
 * write that array. Every field of every entry - and with `customCovers` on, every custom cover's
 * image bytes - had to be copied into one contiguous array about the size of the whole file, and
 * the encoder's output buffer grows by doubling, so the peak was larger still. On a library with
 * custom covers that asked for more heap than the device had: a manual backup with covers died in
 * `ByteArrayOutput.ensureCapacity` asking for a 134 MB allocation with 70 MB left before its growth
 * limit (issue #129), which left an empty backup file behind and nothing written.
 *
 * The wire format does not have to change. `Backup.backupManga` is field 1 and every element of
 * that repeated field is already written as its own tag/length-delimited pair - the exact shape
 * [eu.kanade.tachiyomi.data.backup.BackupReader] walks, one entry per `nextEntry` call. So each
 * entry can be encoded and written on its own, and the concatenation is byte-for-byte what the
 * whole-message encoder produces. The largest allocation the write asks for is one entry instead of
 * the entire library, which is the difference between a backup that fits and one that does not.
 *
 * The caller owns the encoding, because it is the only place that has the models; this class owns
 * the framing and the discipline of writing each record exactly once.
 */
class BackupStreamWrite(private val sink: BufferedSink) {

    /**
     * Writes one already-encoded manga entry as the next element of [MANGA_ENTRIES_FIELD_NUMBER].
     *
     * @return the number of bytes written, tag and length prefix included.
     */
    fun writeEntry(encodedEntry: ByteArray): Int {
        val prefixSize = writeRecordPrefix(sink, MANGA_ENTRIES_FIELD_NUMBER, encodedEntry.size)
        sink.write(encodedEntry)
        return prefixSize + encodedEntry.size
    }

    /**
     * Writes the already-encoded remainder of the message: everything except the entries, which
     * [writeEntry] has already written. Callers must pass an encoding of the backup with an empty
     * `backupManga` list, or every entry would appear in the file twice.
     *
     * @return the number of bytes written.
     */
    fun writeRest(encodedRest: ByteArray): Int {
        sink.write(encodedRest)
        return encodedRest.size
    }
}

/**
 * Writes `tag, varint(length)` for a length-delimited record of [payloadSize] bytes and returns how
 * many bytes that prefix occupied.
 *
 * The tag is `(field_number shl 3) or wire_type`, the same unsigned varint
 * [eu.kanade.tachiyomi.data.backup.BackupReader] reads back off the file. Keeping the writer and
 * the reader one expression each means a framing change would have to break both.
 */
internal fun writeRecordPrefix(sink: BufferedSink, fieldNumber: Int, payloadSize: Int): Int {
    require(payloadSize >= 0) { "payload size cannot be negative" }
    val tag = tagOf(fieldNumber)
    sink.writeVarint(tag)
    sink.writeVarint(payloadSize.toLong())
    return varintSize(tag) + varintSize(payloadSize.toLong())
}

/** tag = (field_number shl 3) or wire_type, as the unsigned varint the reader expects. */
internal fun tagOf(fieldNumber: Int): Long =
    (fieldNumber shl 3).toLong() or WIRE_TYPE_LENGTH_DELIMITED.toLong()

/** Bytes the unsigned varint encoding of [value] occupies. */
internal fun varintSize(value: Long): Int {
    var remaining = value
    var size = 1
    while (remaining and 0x7FL.inv() != 0L) {
        remaining = remaining ushr 7
        size++
    }
    return size
}

private fun BufferedSink.writeVarint(value: Long) {
    var remaining = value
    while (remaining and 0x7FL.inv() != 0L) {
        writeByte((remaining and 0x7F).toInt() or 0x80)
        remaining = remaining ushr 7
    }
    writeByte(remaining.toInt())
}
