package upscale.native

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NcnnJniAbiTest {

    @Test
    fun `JNI declarations match the exported C++ symbols`() {
        val names = NcnnUpscaler::class.java.declaredMethods
            .map { it.name }
            .filter { it.startsWith("native") }
            .toSet()

        names shouldBe setOf(
            "nativeGpuCount",
            "nativeCreate",
            "nativeProcess",
            "nativeDestroy",
        )
    }
}
