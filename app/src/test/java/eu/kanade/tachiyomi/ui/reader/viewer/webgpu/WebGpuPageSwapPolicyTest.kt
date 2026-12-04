package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuPageSwapPolicyTest {
    @Test
    fun `compose loaders never leave a background-only fade frame`() {
        shouldFadeDecodedReplacement(true, false, true) shouldBe false
    }

    @Test
    fun `preview finalization and off-screen adoption do not fade`() {
        shouldFadeDecodedReplacement(true, true, false) shouldBe false
        shouldFadeDecodedReplacement(false, false, false) shouldBe false
    }

    @Test
    fun `other on-screen replacements retain upstream fading`() {
        shouldFadeDecodedReplacement(true, false, false) shouldBe true
    }
}
