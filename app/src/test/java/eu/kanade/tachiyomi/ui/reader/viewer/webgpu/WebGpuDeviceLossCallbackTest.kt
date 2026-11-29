package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import ca.mpreg.webgpuviewer.renderer.DeviceLossSignal
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * Which driver loss callbacks may be dropped as a late record from a retired device.
 *
 * The regression this pins is the 2026-11-28 M8_4G session. The renderer held the only device the
 * process had ever created (generation 0), the first page upload's `vkQueueSubmit` failed with
 * `VK_ERROR_OUT_OF_DEVICE_MEMORY`, and the callback's wrapper carried a native handle that did not
 * match the companion's device. The old guard compared the two handles and called the loss
 * `stale device-lost callback for a retired device` - but nothing had been retired, so nothing
 * could be stale. The loss was dropped, no recovery ran, and the reader presented 75 frames into
 * a dead swapchain with `deviceLosses=0` and no image.
 *
 * The guard now treats a mismatch as staleness only when the handle is one this process actually
 * retired, or when the reason says the callback never described a live session (a discarded
 * creation, a cancelled callback, a device we destroyed ourselves).
 */
@Execution(ExecutionMode.CONCURRENT)
class WebGpuDeviceLossCallbackTest {

    private fun stale(
        callback: Long,
        current: Long?,
        retired: Set<Long> = emptySet(),
        reason: Int = DeviceLossSignal.REASON_UNKNOWN,
    ) = DeviceLossSignal.isStaleDeviceLossCallback(callback, current, retired, reason)

    @Test
    fun `the live device's own loss is accepted`() {
        stale(callback = 7, current = 7) shouldBe false
    }

    @Test
    fun `a foreign handle with a driver fault is the session's loss, not a stale record`() {
        // The 2026-11-28 shape: nothing was retired, so a mismatched handle cannot name a
        // retired device.
        stale(callback = 9, current = 7, retired = emptySet()) shouldBe false
    }

    @Test
    fun `a zero callback handle is still the session's loss while nothing is retired`() {
        stale(callback = 0, current = 7) shouldBe false
    }

    @Test
    fun `a handle this process retired is a stale record`() {
        stale(callback = 9, current = 7, retired = setOf(9L)) shouldBe true
    }

    @Test
    fun `a retired handle stays stale even when the reason is a real fault`() {
        // The record may be dispatched long after `destroy()` and still names the old fault.
        stale(
            callback = 9,
            current = 7,
            retired = setOf(9L),
            reason = DeviceLossSignal.REASON_UNKNOWN,
        ) shouldBe true
    }

    @Test
    fun `a discarded device creation is not this session's loss`() {
        stale(
            callback = 9,
            current = 7,
            reason = DeviceLossSignal.REASON_FAILED_CREATION,
        ) shouldBe true
    }

    @Test
    fun `a device we destroyed ourselves is not this session's loss`() {
        stale(callback = 9, current = 7, reason = DeviceLossSignal.REASON_DESTROYED) shouldBe true
    }

    @Test
    fun `a cancelled callback is not this session's loss`() {
        stale(
            callback = 9,
            current = 7,
            reason = DeviceLossSignal.REASON_CALLBACK_CANCELLED,
        ) shouldBe true
    }

    @Test
    fun `a callback with no current device is stale`() {
        stale(callback = 7, current = null) shouldBe true
    }

    @Test
    fun `a matching handle wins over the retired set`() {
        stale(callback = 7, current = 7, retired = setOf(7L)) shouldBe false
    }
}
