package eu.kanade.tachiyomi.source

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class PagePreviewInfoTest {

    @Test
    fun `two argument constructor is part of the public JVM API`() {
        val constructor = PagePreviewInfo::class.java.getConstructor(
            Int::class.javaPrimitiveType,
            String::class.java,
        )

        val preview = constructor.newInstance(7, "https://example.com/preview.jpg")

        preview.index shouldBe 7
        preview.imageUrl shouldBe "https://example.com/preview.jpg"
    }

    @Test
    fun `two argument constructor starts with no download progress`() {
        val preview = PagePreviewInfo(0, "https://example.com/preview.jpg")

        preview.progress.value shouldBe -1
    }

    @Test
    fun `two argument constructor gives each preview independent progress`() {
        val first = PagePreviewInfo(0, "https://example.com/first.jpg")
        val second = PagePreviewInfo(1, "https://example.com/second.jpg")

        first.update(bytesRead = 50, contentLength = 100, done = false)

        first.progress.value shouldBe 50
        second.progress.value shouldBe -1
    }
}
