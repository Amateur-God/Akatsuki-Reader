package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import eu.kanade.tachiyomi.ui.reader.shouldPersistReadingPosition
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuIncognitoPolicyTest {
    @Test
    fun `incognito never persists a separate WebGPU position`() {
        shouldPersistReadingPosition(incognitoMode = true) shouldBe false
    }

    @Test
    fun `ordinary reading keeps the existing fine-grained position`() {
        shouldPersistReadingPosition(incognitoMode = false) shouldBe true
    }
}
