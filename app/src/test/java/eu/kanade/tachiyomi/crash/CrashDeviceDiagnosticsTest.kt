package eu.kanade.tachiyomi.crash

import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class CrashDeviceDiagnosticsTest {
    @Test
    fun `native crash details are rendered`() {
        val rendered = CrashDeviceDiagnostics(
            board = "pineapple",
            supportedAbis = listOf("arm64-v8a"),
            nativeHeapAllocatedBytes = 9L * 1024 * 1024,
            nativeHeapFreeBytes = 3L * 1024 * 1024,
        ).render()

        rendered shouldContain "Device board: pineapple"
        rendered shouldContain "Supported ABIs: arm64-v8a"
        rendered shouldContain "64-bit process: true"
        rendered shouldContain "Native heap: 9MB allocated / 3MB free"
    }

    @Test
    fun `unavailable native details are explicit`() {
        val rendered = CrashDeviceDiagnostics().render()

        rendered shouldContain "Device board: unknown"
        rendered shouldContain "Supported ABIs: unknown"
        rendered shouldContain "Native heap: unknown"
    }
}
