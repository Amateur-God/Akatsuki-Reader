// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import kotlin.math.max

/**
 * Rate limit for page **uploads** on drivers that cannot survive a burst of them.
 *
 * The 2026-11-30 M8_4G dumps are the shape: the first reader session loses the device on nearly
 * every upload (32 losses in 19s, no page ever drawn), and scrolling quickly puts it straight
 * back into the same loop, while a session that settles then reads with **zero** losses. The
 * failure is therefore burst-driven, not a hard inability to upload at all - a steady trickle the
 * driver keeps up with works. Uploading as fast as the decode worker can produce pages is exactly
 * what a chapter open and a fast scroll both manufacture.
 *
 * Two clocks, one answer:
 *
 * - a floor on the gap between two uploads, so a scroll cannot queue them back to back;
 * - a longer floor after a device loss, so the recovery is not immediately asked to prove itself
 *   with the same burst that just killed it.
 *
 * The state is process-wide on purpose: the render thread, the device and the driver are
 * process-wide too, so a second viewer must not get its own allowance to spend against the same
 * driver. Only PowerVR pays for this; every other adapter keeps the old, unthrottled path.
 *
 * Pure arithmetic so `UploadPaceHarness` can assert it offline; the suspend half is one `delay`.
 */
internal object WebGpuUploadPace {

    /** Minimum gap between two page uploads on PowerVR. */
    const val BETWEEN_UPLOADS_MS = 250L

    /** Minimum gap between a device loss and the next upload attempted after it. */
    const val AFTER_DEVICE_LOSS_MS = 1500L

    @Volatile
    private var lastUploadAtMs = 0L

    @Volatile
    private var lastLossAtMs = 0L

    /** Stamp a device loss, from the viewer's loss listener. */
    fun noteDeviceLoss(nowMs: Long) {
        lastLossAtMs = nowMs
    }

    /**
     * How long the caller should wait before uploading, in milliseconds; 0 means go now.
     *
     * Negative clock differences (a wall-clock adjustment) read as "long enough", never as a
     * negative delay. A zero stamp means "never happened", which imposes no wait.
     */
    fun delayMs(nowMs: Long, powerVr: Boolean): Long {
        if (!powerVr) return 0L
        val sinceUpload = if (lastUploadAtMs == 0L || nowMs < lastUploadAtMs) {
            Long.MAX_VALUE
        } else {
            nowMs - lastUploadAtMs
        }
        val sinceLoss = if (lastLossAtMs == 0L || nowMs < lastLossAtMs) {
            Long.MAX_VALUE
        } else {
            nowMs - lastLossAtMs
        }
        return max(BETWEEN_UPLOADS_MS - sinceUpload, AFTER_DEVICE_LOSS_MS - sinceLoss).coerceAtLeast(0L)
    }

    /** Records that an upload is starting now. Call after [delayMs]'s wait has elapsed. */
    fun noteUploadStarted(nowMs: Long) {
        lastUploadAtMs = nowMs
    }
}
