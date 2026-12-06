package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * The provider's gate order - the single decision behind which viewer a reader gets.
 *
 * The user's switches outrank the renderer probe, because probing initialises the GPU device.
 * Paged-only is a mode gate, not a health decision. **There is deliberately no health
 * gate**: the WebGPU renderer is the reader's standard viewer, and a device's past sessions can
 * never demote it to the legacy pager. That is asserted in `WebGpuFallbackScenarioTest`.
 */
// The probe flag is instance state shared by the helper below, so methods of this class run on one
// thread; the policy itself is pure and needs no isolation from other classes.
@Execution(ExecutionMode.SAME_THREAD)
class WebGpuOfferTest {

    private var probed = false

    private fun offer(
        wantsHighQuality: Boolean = true,
        pagedOnly: Boolean = false,
        isContinuous: Boolean = false,
        available: Boolean = true,
    ) = webGpuOfferFor(
        wantsHighQuality = wantsHighQuality,
        pagedOnly = pagedOnly,
        isContinuous = isContinuous,
    ) {
        probed = true
        available
    }

    @Test
    fun `a wanted, available renderer is offered`() {
        probed = false
        offer() shouldBe WebGpuOffer.OFFERED
        probed.shouldBeTrue()
    }

    @Test
    fun `the switch being off declines without probing the renderer`() {
        probed = false
        offer(wantsHighQuality = false) shouldBe WebGpuOffer.SWITCH_OFF
        // The probe initialises the device; a reader that will not use it must not create one.
        probed.shouldBeFalse()
    }

    @Test
    fun `an unavailable renderer is the last gate`() {
        probed = false
        offer(available = false) shouldBe WebGpuOffer.RENDERER_UNAVAILABLE
        probed.shouldBeTrue()
    }

    @Test
    fun `the switch outranks an unavailable renderer`() {
        offer(wantsHighQuality = false, available = false) shouldBe WebGpuOffer.SWITCH_OFF
    }

    @Test
    fun `the offer has no health state to consult`() {
        // The signature is the assertion: no session-health input can demote the renderer.
        // A re-added strike count would have to change this file, `WebGpuOfferHarness` and the
        // provider, which is the point of pinning it.
        offer() shouldBe WebGpuOffer.OFFERED
    }

    @Test
    fun `paged-only declines continuous modes without probing`() {
        probed = false
        offer(pagedOnly = true, isContinuous = true) shouldBe WebGpuOffer.SWITCH_OFF
        probed.shouldBeFalse()
    }

    @Test
    fun `paged-only still offers paged modes`() {
        probed = false
        offer(pagedOnly = true, isContinuous = false) shouldBe WebGpuOffer.OFFERED
        probed.shouldBeTrue()
    }

    @Test
    fun `paged-only off keeps continuous modes offered`() {
        offer(pagedOnly = false, isContinuous = true) shouldBe WebGpuOffer.OFFERED
    }
}
