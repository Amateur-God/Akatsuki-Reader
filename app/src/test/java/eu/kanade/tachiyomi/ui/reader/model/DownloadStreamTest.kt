package eu.kanade.tachiyomi.ui.reader.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.IOException

@Execution(ExecutionMode.CONCURRENT)
class DownloadStreamTest {
    @Test
    fun `peek is non-consuming and bounded`() {
        val stream = DownloadStream()
        val bytes = byteArrayOf(1, 2, 3, 4)
        stream.append(bytes, 0, bytes.size)

        stream.peek(2).toList() shouldBe listOf(1.toByte(), 2.toByte())
        stream.peek(100).toList() shouldBe bytes.toList()

        val reader = stream.reader()
        reader.read() shouldBe 1
        reader.read() shouldBe 2
        stream.finish()
        reader.read() shouldBe 3
        reader.read() shouldBe 4
        reader.read() shouldBe -1
    }

    @Test
    fun `peek of an unfinished stream does not finish its reader`() {
        val stream = DownloadStream()
        stream.append(byteArrayOf(9, 8), 0, 2)
        stream.peek(1).toList() shouldBe listOf(9.toByte())
        val reader = stream.reader()
        reader.read() shouldBe 9
        stream.finish()
        reader.read() shouldBe 8
        reader.read() shouldBe -1
    }

    @Test
    fun `closing a reader drops the retained download`() {
        val stream = DownloadStream()
        stream.append(byteArrayOf(1), 0, 1)
        val reader = stream.reader()
        reader.close()
        shouldThrow<IOException> { reader.read() }
    }
}
