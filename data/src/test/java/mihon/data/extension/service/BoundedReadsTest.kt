package mihon.data.extension.service

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import okio.Buffer
import okio.buffer
import okio.gzip
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.IOException

/**
 * Remote extension indexes are bounded before they reach the decoder (#100, #114).
 */
@Execution(ExecutionMode.CONCURRENT)
class BoundedReadsTest {

    @Test
    fun `a body inside the limit is returned whole`() {
        Buffer().writeUtf8("0123456789").readBoundedByteArray(maxBytes = 10).size shouldBe 10
    }

    @Test
    fun `a body exactly at the limit is allowed`() {
        val source = Buffer().write(ByteArray(8) { it.toByte() })

        source.readBoundedByteArray(maxBytes = 8).size shouldBe 8
    }

    @Test
    fun `a body one byte over the limit is refused`() {
        val source = Buffer().write(ByteArray(9))

        val error = runCatching { source.readBoundedByteArray(maxBytes = 8) }.exceptionOrNull()

        error.shouldBeInstanceOf<IOException>()
        error.message.orEmpty().contains("too large") shouldBe true
    }

    @Test
    fun `an empty body reads as empty rather than failing`() {
        Buffer().readBoundedByteArray(maxBytes = 8).size shouldBe 0
    }

    @Test
    fun `a non-positive limit is a programming error`() {
        runCatching { Buffer().readBoundedByteArray(maxBytes = 0) }
            .exceptionOrNull()
            .shouldBeInstanceOf<IllegalArgumentException>()
    }

    @Test
    fun `a streamed body inside the limit is read whole`() {
        val source = Buffer().write(ByteArray(64) { it.toByte() }).withByteLimit(maxBytes = 64)

        source.readByteArray().size shouldBe 64
    }

    @Test
    fun `a streamed body past the limit fails while it is being read`() {
        val source = Buffer().write(ByteArray(65) { it.toByte() }).withByteLimit(maxBytes = 64)

        val error = runCatching { source.readByteArray() }.exceptionOrNull()

        error.shouldBeInstanceOf<IOException>()
        error.message.orEmpty().contains("too large") shouldBe true
    }

    @Test
    fun `a small gzipped body that expands past the limit is refused`() {
        // 4 MiB of a repeated byte compresses to a few kilobytes; the cap is on the expanded
        // stream, so the read must fail even though the wire body is tiny.
        val expanded = ByteArray(4 * 1024 * 1024) { 'a'.code.toByte() }
        val gzipped = Buffer().also { sink ->
            val writer = okio.GzipSink(sink).buffer()
            writer.write(expanded)
            writer.close()
        }.readByteArray()

        (gzipped.size < expanded.size) shouldBe true

        val source = okio.GzipSource(Buffer().write(gzipped)).buffer().withByteLimit(maxBytes = 1_024L * 1024)

        val error = runCatching { source.readByteArray() }.exceptionOrNull()

        error.shouldBeInstanceOf<IOException>()
        error.message.orEmpty().contains("too large") shouldBe true
    }

    @Test
    fun `the real index sizes are accepted`() {
        // Nox manga index.json is 1_892_838 B and Aniyomi's list is 134_064 B today; both must
        // pass the cap that the protobuf branches already had.
        listOf(1_892_838, 134_064).forEach { size ->
            val source = Buffer().write(ByteArray(size)).withByteLimit()

            source.readByteArray().size shouldBe size
        }
    }
}
