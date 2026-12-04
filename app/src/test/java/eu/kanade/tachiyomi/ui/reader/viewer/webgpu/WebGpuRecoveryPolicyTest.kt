package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuRecoveryPolicyTest {
    @Test
    fun `current rebuild always installs a live shell`() {
        recoveredPageAction(wasCurrent = true, requeue = true) shouldBe
            RecoveredPageAction(installReplacement = true, updateCurrent = true, queue = true)
        recoveredPageAction(wasCurrent = true, requeue = false) shouldBe
            RecoveredPageAction(installReplacement = true, updateCurrent = true, queue = false)
    }

    @Test
    fun `non-current rebuild only installs a shell for requeue`() {
        recoveredPageAction(wasCurrent = false, requeue = true) shouldBe
            RecoveredPageAction(installReplacement = true, updateCurrent = false, queue = true)
        recoveredPageAction(wasCurrent = false, requeue = false) shouldBe
            RecoveredPageAction(installReplacement = false, updateCurrent = false, queue = false)
    }
}
