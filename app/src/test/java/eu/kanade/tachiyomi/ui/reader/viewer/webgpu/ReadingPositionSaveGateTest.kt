package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class ReadingPositionSaveGateTest {
    @Test
    fun `a rapid second write is coalesced`() {
        val gate = ReadingPositionSaveGate(500)
        gate.shouldSave(chapterId = 1, now = 1_000, force = false) shouldBe true
        gate.shouldSave(chapterId = 1, now = 1_100, force = false) shouldBe false
    }

    @Test
    fun `a final write bypasses the throttle`() {
        val gate = ReadingPositionSaveGate(500)
        gate.shouldSave(chapterId = 1, now = 1_000, force = false) shouldBe true
        gate.shouldSave(chapterId = 1, now = 1_100, force = false) shouldBe false
        gate.shouldSave(chapterId = 1, now = 1_101, force = true) shouldBe true
    }

    @Test
    fun `a chapter change writes immediately`() {
        val gate = ReadingPositionSaveGate(500)
        gate.shouldSave(chapterId = 1, now = 1_000, force = false) shouldBe true
        gate.shouldSave(chapterId = 2, now = 1_001, force = false) shouldBe true
    }

    @Test
    fun `the ordinary interval and clock rollback still write`() {
        val gate = ReadingPositionSaveGate(500)
        gate.shouldSave(chapterId = 1, now = 1_000, force = false) shouldBe true
        gate.shouldSave(chapterId = 1, now = 1_500, force = false) shouldBe true
        gate.shouldSave(chapterId = 1, now = 900, force = false) shouldBe true
    }
}
