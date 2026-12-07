package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuMemoryBudgetActionTest {
    private fun action(
        actedAt: MemoryPressure? = null,
        previous: MemoryPressure? = null,
        current: MemoryPressure,
        stableFor: Long = 0L,
        sinceShrink: Long = RECOVER_COOLDOWN_MS + 1,
        shouldShrink: Boolean = current >= MemoryPressure.TIGHT,
        explicitTrim: Boolean = false,
    ) = memoryBudgetAction(
        actedAtPressure = actedAt,
        current = current,
        currentUnchangedForMs = stableFor,
        sinceShrinkMs = sinceShrink,
        shouldShrink = shouldShrink,
        explicitTrim = explicitTrim,
    )

    @Test
    fun `steady pressure never sheds twice`() {
        action(current = MemoryPressure.TIGHT) shouldBe MemoryBudgetAction.SHED
        action(actedAt = MemoryPressure.TIGHT, current = MemoryPressure.TIGHT) shouldBe MemoryBudgetAction.NONE
    }

    @Test
    fun `recovery happens after the improved level remains stable not only on its first sample`() {
        action(
            actedAt = MemoryPressure.TIGHT,
            previous = MemoryPressure.TIGHT,
            current = MemoryPressure.ROOMY,
            stableFor = 0,
            shouldShrink = false,
        ) shouldBe MemoryBudgetAction.NONE
        action(
            actedAt = MemoryPressure.TIGHT,
            previous = MemoryPressure.ROOMY,
            current = MemoryPressure.ROOMY,
            stableFor = RECOVERY_STABLE_MS,
            shouldShrink = false,
        ) shouldBe MemoryBudgetAction.RECOVER
    }

    @Test
    fun `a new squeeze after recovery is answered`() {
        action(actedAt = null, previous = MemoryPressure.ROOMY, current = MemoryPressure.TIGHT) shouldBe
            MemoryBudgetAction.SHED
    }

    @Test
    fun `a low RAM device rearms without restoring a budget it must keep shrunk`() {
        action(
            actedAt = MemoryPressure.TIGHT,
            previous = MemoryPressure.ROOMY,
            current = MemoryPressure.ROOMY,
            stableFor = RECOVERY_STABLE_MS,
            shouldShrink = true,
        ) shouldBe MemoryBudgetAction.REARM
        action(actedAt = MemoryPressure.ROOMY, current = MemoryPressure.ROOMY, shouldShrink = true) shouldBe
            MemoryBudgetAction.NONE
        action(actedAt = MemoryPressure.ROOMY, current = MemoryPressure.TIGHT) shouldBe MemoryBudgetAction.SHED
    }

    @Test
    fun `an explicit platform trim is a new signal even at the sampled level`() {
        action(
            actedAt = MemoryPressure.TIGHT,
            current = MemoryPressure.TIGHT,
            explicitTrim = true,
        ) shouldBe MemoryBudgetAction.SHED
    }

    @Test
    fun `an explicit trim at ROOMY sheds then recovers after stability`() {
        action(
            actedAt = MemoryPressure.TIGHT,
            current = MemoryPressure.ROOMY,
            shouldShrink = false,
            explicitTrim = true,
        ) shouldBe MemoryBudgetAction.SHED
        action(
            actedAt = MemoryPressure.ROOMY,
            current = MemoryPressure.ROOMY,
            stableFor = RECOVERY_STABLE_MS,
            shouldShrink = false,
        ) shouldBe MemoryBudgetAction.RECOVER
    }

    @Test
    fun `an ordinary poll at the same level stays quiet`() {
        action(
            actedAt = MemoryPressure.TIGHT,
            current = MemoryPressure.TIGHT,
            explicitTrim = false,
        ) shouldBe MemoryBudgetAction.NONE
    }

    @Test
    fun `recovery still respects its cooldown and stability window`() {
        action(
            actedAt = MemoryPressure.TIGHT,
            previous = MemoryPressure.ROOMY,
            current = MemoryPressure.ROOMY,
            stableFor = RECOVERY_STABLE_MS,
            sinceShrink = RECOVER_COOLDOWN_MS,
            shouldShrink = false,
        ) shouldBe MemoryBudgetAction.NONE
        action(
            actedAt = MemoryPressure.TIGHT,
            previous = MemoryPressure.ROOMY,
            current = MemoryPressure.ROOMY,
            stableFor = RECOVERY_STABLE_MS - 1,
            shouldShrink = false,
        ) shouldBe MemoryBudgetAction.NONE
    }

    @Test
    fun `improvement to TIGHT is not a full recovery`() {
        action(
            actedAt = MemoryPressure.CRITICAL,
            previous = MemoryPressure.TIGHT,
            current = MemoryPressure.TIGHT,
            stableFor = RECOVERY_STABLE_MS,
            shouldShrink = true,
        ) shouldBe MemoryBudgetAction.NONE
    }
}
