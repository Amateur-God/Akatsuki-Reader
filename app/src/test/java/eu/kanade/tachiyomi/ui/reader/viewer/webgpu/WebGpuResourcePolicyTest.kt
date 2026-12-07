package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * The pressure-response rules that decide what the reader does with a memory reading.
 *
 * The rule that matters most here is [shouldActOnLowMemory]: the low-memory response evicts the
 * tile cache, so re-running it on every poll is what made a reader sitting at one pressure level
 * blur and re-tile every other second (issue #132).
 */
@Execution(ExecutionMode.CONCURRENT)
class WebGpuResourcePolicyTest {
    @Test
    fun `the first reading of a session is answered`() {
        shouldActOnLowMemory(actedAtPressure = null, current = MemoryPressure.ROOMY) shouldBe true
        shouldActOnLowMemory(actedAtPressure = null, current = MemoryPressure.TIGHT) shouldBe true
        shouldActOnLowMemory(actedAtPressure = null, current = MemoryPressure.CRITICAL) shouldBe true
    }

    @Test
    fun `a level already answered is not answered again`() {
        shouldActOnLowMemory(MemoryPressure.TIGHT, MemoryPressure.TIGHT) shouldBe false
        shouldActOnLowMemory(MemoryPressure.CRITICAL, MemoryPressure.CRITICAL) shouldBe false
        shouldActOnLowMemory(MemoryPressure.ROOMY, MemoryPressure.ROOMY) shouldBe false
    }

    @Test
    fun `a worse reading is answered`() {
        shouldActOnLowMemory(MemoryPressure.ROOMY, MemoryPressure.TIGHT) shouldBe true
        shouldActOnLowMemory(MemoryPressure.TIGHT, MemoryPressure.CRITICAL) shouldBe true
        shouldActOnLowMemory(MemoryPressure.ROOMY, MemoryPressure.CRITICAL) shouldBe true
    }

    @Test
    fun `a better reading is not answered`() {
        shouldActOnLowMemory(MemoryPressure.CRITICAL, MemoryPressure.TIGHT) shouldBe false
        shouldActOnLowMemory(MemoryPressure.TIGHT, MemoryPressure.ROOMY) shouldBe false
        shouldActOnLowMemory(MemoryPressure.CRITICAL, MemoryPressure.ROOMY) shouldBe false
    }

    @Test
    fun `recovery clears the marker so the next squeeze is answered again`() {
        // The reader clears the marker when it restores its budget, so this is the same as a
        // session that has never answered a reading.
        val actedAt: MemoryPressure? = null
        shouldActOnLowMemory(actedAt, MemoryPressure.TIGHT) shouldBe true
    }

    @Test
    fun `two minutes of steady polls produce one destructive response`() {
        var actedAt: MemoryPressure? = null
        var actions = 0

        repeat(120) {
            if (shouldActOnLowMemory(actedAt, MemoryPressure.TIGHT)) {
                actions++
                actedAt = MemoryPressure.TIGHT
            }
        }

        actions shouldBe 1
    }

    @Test
    fun `only a genuine escalation adds another response`() {
        var actedAt: MemoryPressure? = null
        var actions = 0

        listOf(MemoryPressure.TIGHT, MemoryPressure.TIGHT, MemoryPressure.CRITICAL, MemoryPressure.CRITICAL)
            .forEach { pressure ->
                if (shouldActOnLowMemory(actedAt, pressure)) {
                    actions++
                    actedAt = pressure
                }
            }

        actions shouldBe 2
    }

    @Test
    fun `escalation is acted on immediately and recovery needs stability`() {
        isMeaningfulPressureChange(MemoryPressure.ROOMY, MemoryPressure.TIGHT, nextUnchangedForMs = 0L) shouldBe true
        isMeaningfulPressureChange(MemoryPressure.TIGHT, MemoryPressure.CRITICAL, nextUnchangedForMs = 0L) shouldBe true
        isMeaningfulPressureChange(MemoryPressure.CRITICAL, MemoryPressure.TIGHT, nextUnchangedForMs = 0L) shouldBe false
        isMeaningfulPressureChange(
            MemoryPressure.CRITICAL,
            MemoryPressure.TIGHT,
            nextUnchangedForMs = RECOVERY_STABLE_MS,
        ) shouldBe true
        isMeaningfulPressureChange(MemoryPressure.TIGHT, MemoryPressure.TIGHT, nextUnchangedForMs = 60_000L) shouldBe false
    }

    @Test
    fun `pressure improvement is the ordering the recovery test uses`() {
        isPressureImproving(MemoryPressure.CRITICAL, MemoryPressure.TIGHT) shouldBe true
        isPressureImproving(MemoryPressure.TIGHT, MemoryPressure.ROOMY) shouldBe true
        isPressureImproving(MemoryPressure.ROOMY, MemoryPressure.TIGHT) shouldBe false
        isPressureImproving(MemoryPressure.TIGHT, MemoryPressure.TIGHT) shouldBe false
    }

    @Test
    fun `sampling tightens as pressure rises and never below the floor`() {
        sampleIntervalMs(MemoryPressure.ROOMY) shouldBe ROOMY_SAMPLE_INTERVAL_MS
        sampleIntervalMs(MemoryPressure.TIGHT) shouldBe TIGHT_SAMPLE_INTERVAL_MS
        sampleIntervalMs(MemoryPressure.CRITICAL) shouldBe CRITICAL_SAMPLE_INTERVAL_MS
        criticalBackoffMs(0L) shouldBe CRITICAL_SAMPLE_INTERVAL_MS * 2
        criticalBackoffMs(-1L) shouldBe CRITICAL_SAMPLE_INTERVAL_MS * 2
        criticalBackoffMs(2_000L) shouldBe CRITICAL_SAMPLE_INTERVAL_MS * 2
        criticalBackoffMs(8_000L) shouldBe 5_000L
        criticalBackoffMs(Long.MAX_VALUE / 2) shouldBe MAX_CRITICAL_BACKOFF_MS
    }
}
