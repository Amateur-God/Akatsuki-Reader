// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

// The policy that turns a pressure reading into an *action*, as opposed to a size.
//
// `WebGpuMemoryMath.kt` answers "how much may the reader hold". This file answers the four questions
// every other subsystem in the app now asks of the same live snapshot:
//
//   - has the pressure really changed, or is this a spike that will pass before a cache rebuild
//     would even finish? (`isMeaningfulPressureChange`)
//   - how often is it worth re-reading the system, given how much room is left? (`sampleIntervalMs`)
//   - is this page cheap enough in RGB_565 that the quality loss is worth the bytes?
//     (`shouldDowngradeToRgb565`)
//
// Every one is a decision a user can see - a cache that rebuilt on a passing spike is a visible
// flash, a display pinned at 120Hz is an hour of battery, and RGB_565 on a page that did not need
// it is banding on a gradient. None of them need Android, which is what lets `MemoryBudgetHarness`
// assert them rather than a copy of them.
//
// KMK --> These three imports are load-bearing, not tidiness. This file sits in the reader's own
// package, which declares its own `internal` `DeviceTier` and `MemoryPressure`; without an explicit
// import every reference here would bind to those instead of the shared ones in `core:common`, and
// the reader and the rest of the app would silently disagree about what a tier or a pressure *is*
// while appearing to share this policy. An import is the only thing that makes the seam explicit.
import tachiyomi.core.common.util.system.DeviceTier
import tachiyomi.core.common.util.system.MemoryPressure

/**
 * Whether a pressure transition is worth acting on, or is a spike that will have passed before the
 * rebuild it would trigger even finished.
 *
 * This is hysteresis, and it is a *pair* of rules rather than one threshold because the two
 * directions cost different things. Growing is a visible flash of un-tiled page and a full tile
 * rebuild; shrinking is cheap and is what prevents the OOM. So:
 *
 * - **Escalation is immediate.** Any move to worse pressure is acted on. A device that is about to
 *   lose its GPU device does not benefit from waiting a sample to be sure.
 * - **Recovery needs the reading to have been stable for [RECOVERY_STABLE_MS].** The caller gates
 *   this on [isPressureImproving] *and* its own cooldown; this function supplies the stability half,
 *   because the cooldown is about how long ago the last shrink was and says nothing about whether
 *   the device is merely hovering on the boundary.
 *
 * Without this, a device sitting exactly at a tier's headroom threshold rebuilds its whole page
 * cache several times a minute - which is the oscillation `WebGpuMemoryMonitor`'s cooldown was added
 * to stop, arrived at from the other direction.
 */
internal fun isMeaningfulPressureChange(
    previous: MemoryPressure,
    next: MemoryPressure,
    nextUnchangedForMs: Long,
): Boolean {
    if (next.ordinal > previous.ordinal) return true
    if (next.ordinal < previous.ordinal) return nextUnchangedForMs >= RECOVERY_STABLE_MS
    return false
}

/** Whether [next] is genuinely better than [previous], which is what recovery requires. */
internal fun isPressureImproving(previous: MemoryPressure, next: MemoryPressure): Boolean =
    next.ordinal < previous.ordinal

/**
 * Whether a pressure reading is worth a *low-memory response* - dropping resident pages and
 * evicting the tile cache.
 *
 * The response is destructive: evicting the tile cache is what makes the page under the reader's
 * fingers go blurry and re-tile, which is what issue #132 reported. So this answers "is this a new
 * signal?" rather than "is the device short of memory right now?".
 *
 * A device can sit at one pressure level for the whole session - a 32-bit process whose Java heap
 * sits above the tight threshold is TIGHT from its first sample to its last - and re-running the
 * response on every sample is what turned that steady state into a page that re-tiles every other
 * second. The sizes the budget publishes are the continuous control; this is the edge.
 *
 * - No response yet: act. This is the first reading of the session.
 * - Worse than the level last acted at: act. The device got shorter on memory.
 * - The same level: do not act. It has already been answered.
 *
 * Recovery clears the marker - the caller restores the budget when it does - so a device that
 * climbed back to ROOMY and then fell again is answered again.
 */
internal fun shouldActOnLowMemory(
    actedAtPressure: MemoryPressure?,
    current: MemoryPressure,
): Boolean = actedAtPressure == null || current.ordinal > actedAtPressure.ordinal

internal enum class MemoryBudgetAction {
    NONE,
    SHED,
    RECOVER,
    REARM,
}

/** The monitor's complete destructive/recovery decision for one fresh pressure sample. */
internal fun memoryBudgetAction(
    actedAtPressure: MemoryPressure?,
    current: MemoryPressure,
    currentUnchangedForMs: Long,
    sinceShrinkMs: Long,
    shouldShrink: Boolean,
    explicitTrim: Boolean,
): MemoryBudgetAction {
    if (explicitTrim || (shouldShrink && shouldActOnLowMemory(actedAtPressure, current))) {
        return MemoryBudgetAction.SHED
    }

    // Compare recovery with the level actually acted on, not just the previous poll. The first
    // improved sample starts the stability window; a later sample at that same level completes it.
    // An explicit trim at ROOMY has no lower level to improve to, so its stable, ordinary-budget
    // state is itself the recovery signal.
    val improvedStable = actedAtPressure != null &&
        isMeaningfulPressureChange(actedAtPressure, current, currentUnchangedForMs)
    val roomyAfterExplicitTrim = !shouldShrink && currentUnchangedForMs >= RECOVERY_STABLE_MS
    val stable = actedAtPressure != null && (improvedStable || roomyAfterExplicitTrim)
    if (stable && current <= RECOVER_PRESSURE && sinceShrinkMs > RECOVER_COOLDOWN_MS) {
        // Low-RAM/TINY tiers must remain shrunk even at ROOMY. They still re-arm the next genuine
        // squeeze, but must not restore the larger budget only to shed it again on the next poll.
        return if (shouldShrink) MemoryBudgetAction.REARM else MemoryBudgetAction.RECOVER
    }
    return MemoryBudgetAction.NONE
}

internal const val RECOVER_COOLDOWN_MS = 12_000L
internal val RECOVER_PRESSURE = MemoryPressure.ROOMY

/**
 * How long a candidate pressure must hold before a *recovery* is allowed to act on it.
 *
 * Longer than one sample by design: a device that climbs back to ROOMY for a single 2s tick and
 * then falls again has told us nothing about whether it can hold the larger caches.
 */
internal const val RECOVERY_STABLE_MS = 8_000L

/**
 * How often the system should be re-read, in milliseconds.
 *
 * Tighter pressure means sampling harder, because that is when the answer changes and when acting
 * on a stale reading costs a device loss. But the cadence is bounded at both ends: a device sitting
 * at CRITICAL cannot be helped by reading faster than [CRITICAL_INTERVAL_MS] (the binder call costs
 * more than the information is worth), and a ROOMY device has no reason to be woken at all more
 * often than [ROOMY_INTERVAL_MS] for a value that changes on the scale of seconds.
 *
 * The reader's monitor used to hardcode 4000/2000; the app-wide sampler reuses the same curve so
 * one reading serves both and neither invents a second answer.
 */
internal fun sampleIntervalMs(pressure: MemoryPressure): Long = when (pressure) {
    MemoryPressure.ROOMY -> ROOMY_SAMPLE_INTERVAL_MS
    MemoryPressure.TIGHT -> TIGHT_SAMPLE_INTERVAL_MS
    MemoryPressure.CRITICAL -> CRITICAL_SAMPLE_INTERVAL_MS
}

/** See [sampleIntervalMs]. Four seconds is often enough for a device with room to spare. */
internal const val ROOMY_SAMPLE_INTERVAL_MS = 4_000L

/** See [sampleIntervalMs]. Two seconds: tight memory changes fast enough to be worth the wakeups. */
internal const val TIGHT_SAMPLE_INTERVAL_MS = 2_000L

/** See [sampleIntervalMs]. One second, and never faster - the read itself stops being free here. */
internal const val CRITICAL_SAMPLE_INTERVAL_MS = 1_000L

/**
 * How long a device may sit at [MemoryPressure.CRITICAL] before the sampler stops asking.
 *
 * Sustained CRITICAL means the system is already reclaiming and `onTrimMemory` will fire on its
 * own; polling a dying device every second is the wrong way to find that out. This is a backoff
 * window, not a stop: the sampler doubles out to [MAX_CRITICAL_BACKOFF_MS] and then holds, so a
 * device that genuinely recovers is noticed within one window rather than at the next chapter.
 */
internal fun criticalBackoffMs(continuousCriticalMs: Long): Long =
    (CRITICAL_SAMPLE_INTERVAL_MS + continuousCriticalMs / 2)
        .coerceAtLeast(CRITICAL_SAMPLE_INTERVAL_MS * 2)
        .coerceAtMost(MAX_CRITICAL_BACKOFF_MS)

/** Ceiling for [criticalBackoffMs]. */
internal const val MAX_CRITICAL_BACKOFF_MS = 16_000L

/**
 * Whether a page of [bytes] decoded at [width] x [height] should be copied to RGB_565.
 *
 * RGB_565 halves the bytes of RGBA_8888 and is the right trade for exactly one kind of page: large,
 * and photographic or painted rather than flat colour. It is the *wrong* trade for a page with
 * smooth gradients (banding) or sharp line art on white (colour fringing on the antialiased edge),
 * and both of those describe most manga.
 *
 * The rule this replaces was `isLowRamDevice && bytes > 32MB` - a device-size question asked of a
 * page property, which is the same category error the reader already fixed for `maxPageBytes`. Two
 * inputs decide it instead:
 *
 * - **The live budget.** A device with room should keep full colour on any page; only pressure makes
 *   the halving worth its quality cost.
 * - **The page's own size.** A 2MB page's halving saves 2MB and is never worth visible banding, so
 *   there is an absolute floor below which the answer is always no.
 */
internal fun shouldDowngradeToRgb565(
    bytes: Long,
    width: Int,
    height: Int,
    pressure: MemoryPressure,
): Boolean {
    if (width <= 0 || height <= 0) return false
    if (bytes < RGB565_MIN_BYTES) return false
    // A ROOMY device keeps full colour whatever the page costs: the whole point of the budget is
    // that the trade is made only when memory is actually short.
    if (pressure == MemoryPressure.ROOMY) return false
    return true
}

/**
 * Smallest page that is worth halving.
 *
 * Below this the saving is noise and the banding is not - and a page this small is not what puts a
 * device under pressure in the first place.
 */
internal const val RGB565_MIN_BYTES = 48L * 1024 * 1024

/**
 * How many decode workers the reader's decode pool should run.
 *
 * KMK --> One worker on a small device is not a performance choice: two concurrent decodes double
 * the transient bitmap spike that the byte budget exists to prevent, so a TINY/SMALL device running
 * two is the shape that loses the GPU device two pages into a comic. The second worker is granted
 * only when the tier can hold it *and* live pressure is not already short.
 *
 * The room test uses the reader's *own* scaled ceilings (this file's neighbours in
 * `WebGpuMemoryMath.kt`), not the shared app-wide `imageCacheBytes` figure. They are different
 * quantities: the shared one sizes Coil's LRU, while `scaledDecodedPagesBytes` is what a decode
 * worker actually draws from. Deriving workers from the cache size gave a LARGE device three workers
 * where the reader has always run two, which is the kind of silent budget inflation this function
 * exists to avoid.
 */
internal fun decodeParallelismFor(tier: DeviceTier, pressure: MemoryPressure): Int {
    if (tier <= DeviceTier.SMALL) return 1
    // Room for a second worker means the resident budget still holds two pages' worth after this
    // one is subtracted - the same `fitsWorkingSet` test the height-match gate uses, so the two
    // cannot disagree about what "enough room" means.
    val roomForTwo = fitsWorkingSet(DECODE_WORKER_TRANSIENT_BYTES, scaledDecodedPagesBytes(tier, pressure))
    return if (pressure == MemoryPressure.ROOMY && roomForTwo) DECODE_WORKERS else 1
}

/** The reader's worker ceiling. Two, and never more: see [decodeParallelismFor]. */
internal const val DECODE_WORKERS = 2

/**
 * A decode worker's transient working set, used only as a *unit* for the room test.
 *
 * One webtoon segment is roughly 47MB of texture, so a worker's spike is on that order. The figure
 * is deliberately conservative rather than measured: it only has to be big enough that a device
 * genuinely short on memory answers "no room", and `fitsWorkingSet` doubles it, which errs toward
 * one worker.
 */
internal val DECODE_WORKER_TRANSIENT_BYTES = 24L * 1024 * 1024
// KMK <--
