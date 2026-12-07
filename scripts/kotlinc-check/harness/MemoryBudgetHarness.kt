// Runs the REAL memory arithmetic (compiled straight from app/.../WebGpuMemoryMath.kt).
//
// This is the file that replaced `isLowRamDevice`, and the fold is deliberately not obvious:
//
//   - the RAM count picks a coarse bucket;
//   - the vendor's low-RAM mark folds a large-but-marked device down to MEDIUM;
//   - a 32-bit userspace is capped at SMALL regardless, because its whole ~3GB address space is
//     shared between the Java heap, the native decode buffers and the GPU's own allocations.
//
// Each of those is a decision a reader can see: how many pages stay resident, how large a decoded
// page may be before it is downsampled, and whether a small device runs one decode worker or two.
// Getting one wrong is not a crash - it is a reader that quietly OOMs two pages into a comic, or a
// 12GB phone that runs like a 2GB one.

import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.DECODE_WORKERS
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.DeviceTier
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.MAX_CRITICAL_BACKOFF_MS
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.MemoryBudgetAction
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.MemoryPressure
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.RECOVERY_STABLE_MS
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.RECOVER_COOLDOWN_MS
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.criticalBackoffMs
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.memoryBudgetAction
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.budgetScaleFor
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.decodeParallelismFor
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.deviceTierFor
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.deviceTierOfTotalMem
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.downsampleTargetForDisplay
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.fitsWorkingSet
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.memoryHeadroom
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.memoryPressureOf
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.pixelScaleFor
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.resolvePixelCeiling
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.scaledDecodedPagesBytes
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.scaledDecodedPixelsFloor
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.scaledJxlPageBytes
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.scaledMaxPageBytes
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.scaledTileCacheBytes
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.shouldActOnLowMemory

private const val MB = 1024L * 1024L
private const val GB = 1024L * MB

private var failures = 0

private fun check(label: String, cond: Boolean) {
    if (!cond) {
        failures++
        println("FAIL: $label")
    } else {
        println("ok: $label")
    }
}

fun main() {
    // --- the size class, by RAM -----------------------------------------------------------
    check("1GB is TINY", deviceTierFor(1L * GB, false, true) == DeviceTier.TINY)
    check("2GB minus a byte is TINY", deviceTierFor(2L * GB - 1, false, true) == DeviceTier.TINY)
    check("2GB is SMALL", deviceTierFor(2L * GB, false, true) == DeviceTier.SMALL)
    check("3GB is MEDIUM", deviceTierFor(3L * GB, false, true) == DeviceTier.MEDIUM)
    check("6GB is LARGE", deviceTierFor(6L * GB, false, true) == DeviceTier.LARGE)
    check("12GB is XLARGE", deviceTierFor(12L * GB, false, true) == DeviceTier.XLARGE)
    check("24GB is still XLARGE", deviceTierFor(24L * GB, false, true) == DeviceTier.XLARGE)

    // --- the vendor low-RAM mark folds a big device down, but only past MEDIUM --------------
    check("a marked 1GB device stays TINY", deviceTierFor(1L * GB, true, true) == DeviceTier.TINY)
    check("a marked 4GB device is folded to MEDIUM", deviceTierFor(4L * GB, true, true) == DeviceTier.MEDIUM)
    check("a marked 8GB device is folded to MEDIUM", deviceTierFor(8L * GB, true, true) == DeviceTier.MEDIUM)
    check("a marked 16GB device is folded to MEDIUM", deviceTierFor(16L * GB, true, true) == DeviceTier.MEDIUM)
    // Folding only happens above MEDIUM: marking a 3GB device changes nothing, because it was
    // already there.
    check("a marked 3GB device is unchanged", deviceTierFor(3L * GB, true, true) == DeviceTier.MEDIUM)

    // --- the ABI cap, which is the non-obvious one ----------------------------------------
    check("32-bit 16GB is capped at SMALL", deviceTierFor(16L * GB, false, false) == DeviceTier.SMALL)
    check("32-bit 6GB is capped at SMALL", deviceTierFor(6L * GB, false, false) == DeviceTier.SMALL)
    check("32-bit 3GB is capped at SMALL", deviceTierFor(3L * GB, false, false) == DeviceTier.SMALL)
    check("32-bit 2GB stays SMALL", deviceTierFor(2L * GB, false, false) == DeviceTier.SMALL)
    check("32-bit 1GB is TINY (below the cap)", deviceTierFor(1L * GB, false, false) == DeviceTier.TINY)
    check("64-bit is unaffected by the cap", deviceTierFor(8L * GB, false, true) == DeviceTier.LARGE)
    // The ABI cap and the low-RAM fold compose; neither undoes the other.
    check("32-bit marked 8GB is capped to SMALL", deviceTierFor(8L * GB, true, false) == DeviceTier.SMALL)

    // --- the no-MemoryInfo fallback -------------------------------------------------------
    check("an unreadable total never becomes TINY", deviceTierOfTotalMem(0L) == deviceTierOfTotalMem(4L * GB))
    check("a negative total falls back too", deviceTierOfTotalMem(-1L) == deviceTierOfTotalMem(4L * GB))

    // --- headroom, not availMem -----------------------------------------------------------
    check("headroom subtracts the threshold", memoryHeadroom(3L * GB, 1L * GB) == 2L * GB)
    check("headroom never goes negative", memoryHeadroom(1L * GB, 3L * GB) == 0L)
    check("headroom is zero when they are equal", memoryHeadroom(2L * GB, 2L * GB) == 0L)

    // --- pressure ---------------------------------------------------------------------------
    val roomy = memoryPressureOf(false, 4L * GB, 0L, 512L * MB, false)
    check("plenty of headroom is ROOMY", roomy == MemoryPressure.ROOMY)

    check("the system's own verdict wins", memoryPressureOf(true, 8L * GB, 0L, 512L * MB, false) == MemoryPressure.CRITICAL)
    // The heap is measured against the runtime ceiling, not the device's RAM - a 512MB heap on a
    // 12GB device is still a full heap.
    check(
        "a nearly full heap is CRITICAL even with headroom",
        memoryPressureOf(false, 8L * GB, 480L * MB, 512L * MB, false) == MemoryPressure.CRITICAL,
    )
    check(
        "a 70%-full heap is TIGHT",
        memoryPressureOf(false, 8L * GB, 360L * MB, 512L * MB, false) == MemoryPressure.TIGHT,
    )
    check(
        "a 69%-full heap is still ROOMY",
        memoryPressureOf(false, 8L * GB, 350L * MB, 512L * MB, false) == MemoryPressure.ROOMY,
    )

    // Headroom thresholds, in the absence of a heap or system signal.
    check("below 256MB headroom is CRITICAL", memoryPressureOf(false, 256L * MB - 1, 0L, 0L, false) == MemoryPressure.CRITICAL)
    check("exactly 256MB headroom is TIGHT", memoryPressureOf(false, 256L * MB, 0L, 0L, false) == MemoryPressure.TIGHT)
    check("512MB headroom is TIGHT", memoryPressureOf(false, 512L * MB, 0L, 0L, false) == MemoryPressure.TIGHT)
    check("just under 1GB headroom is still TIGHT", memoryPressureOf(false, 1L * GB - 1, 0L, 0L, false) == MemoryPressure.TIGHT)
    check("1GB headroom is ROOMY", memoryPressureOf(false, 1L * GB, 0L, 0L, false) == MemoryPressure.ROOMY)
    // A low-RAM device is held to a stricter bar at the top end: 1.5GB would be ROOMY for a normal
    // device but is TIGHT for one the vendor marked.
    check("a low-RAM device needs 2GB to be ROOMY", memoryPressureOf(false, 3L * GB, 0L, 0L, false) == MemoryPressure.ROOMY)
    check("a low-RAM device at 1.5GB is TIGHT", memoryPressureOf(false, 1_536L * MB, 0L, 0L, true) == MemoryPressure.TIGHT)
    check("a normal device at 1.5GB is ROOMY", memoryPressureOf(false, 1_536L * MB, 0L, 0L, false) == MemoryPressure.ROOMY)

    // The ordering is the recovery test, so it has to be monotonic.
    check(
        "pressure is ordered ROOMY < TIGHT < CRITICAL",
        MemoryPressure.ROOMY.ordinal < MemoryPressure.TIGHT.ordinal &&
            MemoryPressure.TIGHT.ordinal < MemoryPressure.CRITICAL.ordinal,
    )

    // --- the scales ---------------------------------------------------------------------------
    check("ROOMY keeps every byte", budgetScaleFor(MemoryPressure.ROOMY) == 1.0f)
    check("TIGHT sheds bytes harder than pixels", budgetScaleFor(MemoryPressure.TIGHT) < pixelScaleFor(MemoryPressure.TIGHT))
    check("CRITICAL sheds bytes hardest", budgetScaleFor(MemoryPressure.CRITICAL) < budgetScaleFor(MemoryPressure.TIGHT))
    check("ROOMY keeps every pixel", pixelScaleFor(MemoryPressure.ROOMY) == 1.0f)

    // --- the pixel ceiling -------------------------------------------------------------------
    val einkPanel = 1_200L * 800L
    check(
        "a small panel caps the tier's ceiling",
        resolvePixelCeiling(DeviceTier.XLARGE.maxDecodedPixels, einkPanel) == einkPanel * 4L,
    )
    check(
        "a 1440p panel is the binding constraint on a big tier",
        resolvePixelCeiling(DeviceTier.XLARGE.maxDecodedPixels, 2_560L * 1_440L) == 2_560L * 1_440L * 4L,
    )
    check(
        "a tiny tier is the binding constraint on a big panel",
        resolvePixelCeiling(DeviceTier.TINY.maxDecodedPixels, 4_000L * 3_000L) == DeviceTier.TINY.maxDecodedPixels,
    )
    // The floor keeps the cap from starving the display itself: 320x240 is below 2MP, and the
    // answer has to be the floor, not the panel.
    check("a tiny panel still gets the pixel floor", resolvePixelCeiling(32L * 1_000 * 1_000, 320L * 240L) == 2L * 1_000 * 1_000)
    check("an unreadable panel means no panel constraint", resolvePixelCeiling(DeviceTier.MEDIUM.maxDecodedPixels, 0L) == DeviceTier.MEDIUM.maxDecodedPixels)

    // --- the byte ceilings, scaled and floored ------------------------------------------------
    val tier = DeviceTier.MEDIUM
    check("ROOMY keeps the tier's decoded budget", scaledDecodedPagesBytes(tier, MemoryPressure.ROOMY) == tier.maxDecodedPagesBytes)
    check("TIGHT shrinks the decoded budget", scaledDecodedPagesBytes(tier, MemoryPressure.TIGHT) < tier.maxDecodedPagesBytes)
    check(
        "CRITICAL shrinks the decoded budget further",
        scaledDecodedPagesBytes(tier, MemoryPressure.CRITICAL) < scaledDecodedPagesBytes(tier, MemoryPressure.TIGHT),
    )
    check("the tile budget scales too", scaledTileCacheBytes(tier, MemoryPressure.CRITICAL) < tier.maxTileCacheBytes)
    check("the page ceiling scales too", scaledMaxPageBytes(tier, MemoryPressure.CRITICAL) < tier.maxPageBytesBytes)
    check("the JXL ceiling scales too", scaledJxlPageBytes(tier, MemoryPressure.CRITICAL) < tier.maxJxlPageBytes)

    // The floors: below these, holding fewer pages stops helping. Even the smallest tier at
    // CRITICAL must stay above its floor, or every scroll becomes a re-decode.
    check(
        "the decoded floor holds at CRITICAL on TINY",
        scaledDecodedPagesBytes(DeviceTier.TINY, MemoryPressure.CRITICAL) >= 64L * MB,
    )
    check(
        "the tile floor holds at CRITICAL on TINY",
        scaledTileCacheBytes(DeviceTier.TINY, MemoryPressure.CRITICAL) >= 16L * MB,
    )
    check(
        "the page floor holds at CRITICAL on TINY",
        scaledMaxPageBytes(DeviceTier.TINY, MemoryPressure.CRITICAL) >= 24L * MB,
    )
    check(
        "the JXL floor holds at CRITICAL on TINY",
        scaledJxlPageBytes(DeviceTier.TINY, MemoryPressure.CRITICAL) >= 8L * MB,
    )
    check(
        "the pixel floor holds at CRITICAL on TINY",
        scaledDecodedPixelsFloor() >= 2L * 1_000 * 1_000,
    )

    // The JXL ceiling is below the page ceiling at every tier and every pressure - JXL costs
    // markedly more per byte than JPEG, and the two must not converge.
    for (t in DeviceTier.entries) {
        for (p in MemoryPressure.entries) {
            check(
                "${t.name} at $p keeps the JXL ceiling below the page ceiling",
                scaledJxlPageBytes(t, p) <= scaledMaxPageBytes(t, p),
            )
        }
    }

    // --- the working-set gate ----------------------------------------------------------------
    check("a page that fits twice over is affordable", fitsWorkingSet(100L * MB, 512L * MB))
    check("a page that exactly fits twice is affordable", fitsWorkingSet(256L * MB, 512L * MB))
    check("a page that does not fit twice is not", !fitsWorkingSet(300L * MB, 512L * MB))
    check("a zero-byte page is affordable", fitsWorkingSet(0L, 512L * MB))
    check("nothing is affordable with no budget", !fitsWorkingSet(1L, 0L))

    // --- the decode-worker count ------------------------------------------------------------
    // The rule this replaced was `tier <= SMALL -> 1 else 2` plus a pressure check. It must keep
    // giving one worker on a small device (two concurrent decodes double the transient bitmap spike
    // the byte budget exists to prevent) and two on a MEDIUM-or-better device with room.
    check("TINY gets one decode worker at every pressure", decodeParallelismFor(DeviceTier.TINY, MemoryPressure.ROOMY) == 1)
    check("SMALL gets one decode worker at every pressure", decodeParallelismFor(DeviceTier.SMALL, MemoryPressure.ROOMY) == 1)
    check("MEDIUM gets two at ROOMY", decodeParallelismFor(DeviceTier.MEDIUM, MemoryPressure.ROOMY) == 2)
    check("LARGE gets two at ROOMY", decodeParallelismFor(DeviceTier.LARGE, MemoryPressure.ROOMY) == 2)
    check("XLARGE gets two at ROOMY", decodeParallelismFor(DeviceTier.XLARGE, MemoryPressure.ROOMY) == 2)
    // Pressure may only ever reduce the count, never raise it - a device under pressure running two
    // workers is the shape that loses the GPU device two pages into a comic.
    for (t in DeviceTier.entries) {
        for (p in MemoryPressure.entries) {
            val n = decodeParallelismFor(t, p)
            check(
                "${t.name} at $p runs between one and ${DECODE_WORKERS} workers",
                n in 1..DECODE_WORKERS,
            )
            if (p != MemoryPressure.ROOMY) {
                check("${t.name} at $p runs no more workers than at ROOMY", n <= decodeParallelismFor(t, MemoryPressure.ROOMY))
            }
        }
    }

    // --- the downsample's fit-axis floor (2026-11-30 M8_4G long-strip report) -----------------
    // The area cap alone shrinks a strip below the panel's fit width, so the display then
    // *upscales* it - the "pixelated" complaint. The floor keeps the width at the panel's.
    check(
        "a 720x6487 strip is NOT downsampled below the 800px fit width",
        downsampleTargetForDisplay(720, 6487, 2_250_000L, 800) == null,
    )
    check(
        "a 1920x1376 spread still downsamples (its width is far above the panel)",
        downsampleTargetForDisplay(1920, 1376, 2_250_000L, 800) != null,
    )
    run {
        val t = downsampleTargetForDisplay(1920, 1376, 2_250_000L, 800)!!
        check("the spread's area is at or under the cap", t.first.toLong() * t.second <= 2_250_000L + 2_000L)
        check("the spread keeps its aspect ratio", t.second == (t.first.toLong() * 1376 / 1920).toInt())
    }
    check(
        "a page already under the cap is left alone",
        downsampleTargetForDisplay(960, 1378, 2_250_000L, 800) == null,
    )
    check(
        "an unknown panel width falls back to the area cap",
        downsampleTargetForDisplay(720, 6487, 2_250_000L, 0) != null,
    )
    check(
        "a narrow original is never enlarged to hit the fit width",
        downsampleTargetForDisplay(400, 9000, 1_000_000L, 800) == null,
    )
    check("a degenerate page is refused", downsampleTargetForDisplay(0, 100, 10L, 800) == null)

    // --- the low-memory response is an edge, not a level (issue #132) ------------------------
    // The response evicts the tile cache, which is what makes the page under the reader's fingers
    // blur and re-tile. A device that sits at one pressure for the whole session must therefore
    // not have the response re-run on every poll.
    check("the first reading is answered", shouldActOnLowMemory(null, MemoryPressure.TIGHT))
    check(
        "a level already answered is not answered again",
        !shouldActOnLowMemory(MemoryPressure.TIGHT, MemoryPressure.TIGHT),
    )
    check(
        "a worse reading is answered",
        shouldActOnLowMemory(MemoryPressure.TIGHT, MemoryPressure.CRITICAL),
    )
    check(
        "a better reading is not answered",
        !shouldActOnLowMemory(MemoryPressure.CRITICAL, MemoryPressure.TIGHT),
    )
    check(
        "a recovered device is answered again",
        shouldActOnLowMemory(null, MemoryPressure.TIGHT),
    )
    var steadyPressure: MemoryPressure? = null
    var steadyActions = 0
    repeat(120) {
        if (shouldActOnLowMemory(steadyPressure, MemoryPressure.TIGHT)) {
            steadyActions++
            steadyPressure = MemoryPressure.TIGHT
        }
    }
    check("two minutes at steady TIGHT shed tiles only once", steadyActions == 1)
    var changingPressure: MemoryPressure? = null
    var changingActions = 0
    listOf(
        MemoryPressure.TIGHT,
        MemoryPressure.TIGHT,
        MemoryPressure.CRITICAL,
        MemoryPressure.CRITICAL,
    ).forEach { pressure ->
        if (shouldActOnLowMemory(changingPressure, pressure)) {
            changingActions++
            changingPressure = pressure
        }
    }
    check("only a genuine pressure escalation adds a second shed", changingActions == 2)
    check("critical polling starts with a real backoff", criticalBackoffMs(0L) == 2_000L)
    check("critical polling cannot back off negatively", criticalBackoffMs(-1L) == 2_000L)
    check("critical polling stays flat during the first two seconds", criticalBackoffMs(2_000L) == 2_000L)
    check("critical polling then backs off progressively", criticalBackoffMs(8_000L) == 5_000L)
    check("critical polling reaches its ceiling", criticalBackoffMs(Long.MAX_VALUE) == MAX_CRITICAL_BACKOFF_MS)
    check(
        "recovery completes on a later stable ROOMY sample",
        memoryBudgetAction(
            actedAtPressure = MemoryPressure.TIGHT,
            current = MemoryPressure.ROOMY,
            currentUnchangedForMs = RECOVERY_STABLE_MS,
            sinceShrinkMs = RECOVER_COOLDOWN_MS + 1,
            shouldShrink = false,
            explicitTrim = false,
        ) == MemoryBudgetAction.RECOVER,
    )
    check(
        "low-RAM recovery rearms without restoring a forbidden larger budget",
        memoryBudgetAction(
            actedAtPressure = MemoryPressure.TIGHT,
            current = MemoryPressure.ROOMY,
            currentUnchangedForMs = RECOVERY_STABLE_MS,
            sinceShrinkMs = RECOVER_COOLDOWN_MS + 1,
            shouldShrink = true,
            explicitTrim = false,
        ) == MemoryBudgetAction.REARM,
    )
    check(
        "an explicit platform trim bypasses the polling edge",
        memoryBudgetAction(
            actedAtPressure = MemoryPressure.TIGHT,
            current = MemoryPressure.TIGHT,
            currentUnchangedForMs = 60_000L,
            sinceShrinkMs = RECOVER_COOLDOWN_MS + 1,
            shouldShrink = true,
            explicitTrim = true,
        ) == MemoryBudgetAction.SHED,
    )
    check(
        "an explicit ROOMY trim also sheds",
        memoryBudgetAction(
            actedAtPressure = MemoryPressure.TIGHT,
            current = MemoryPressure.ROOMY,
            currentUnchangedForMs = 0L,
            sinceShrinkMs = RECOVER_COOLDOWN_MS + 1,
            shouldShrink = false,
            explicitTrim = true,
        ) == MemoryBudgetAction.SHED,
    )
    check(
        "a stable ordinary budget recovers after an explicit ROOMY trim",
        memoryBudgetAction(
            actedAtPressure = MemoryPressure.ROOMY,
            current = MemoryPressure.ROOMY,
            currentUnchangedForMs = RECOVERY_STABLE_MS,
            sinceShrinkMs = RECOVER_COOLDOWN_MS + 1,
            shouldShrink = false,
            explicitTrim = false,
        ) == MemoryBudgetAction.RECOVER,
    )
    check(
        "low-RAM rearm does not shed again on the next ROOMY poll",
        memoryBudgetAction(
            actedAtPressure = MemoryPressure.ROOMY,
            current = MemoryPressure.ROOMY,
            currentUnchangedForMs = 2_000L,
            sinceShrinkMs = RECOVER_COOLDOWN_MS + 1,
            shouldShrink = true,
            explicitTrim = false,
        ) == MemoryBudgetAction.NONE,
    )

    val monitor = java.io.File(
        "app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/HyoukanWebGpuMemory.kt",
    ).readText()
    check("the live monitor uses the complete action policy", "memoryBudgetAction(" in monitor)
    check("the live monitor distinguishes explicit trim", "explicitTrim = reason == \"trim\"" in monitor)
    check("full recovery clears the edge", "state.actedAtPressure = null" in monitor)
    check("low-RAM rearm records ROOMY instead of shedding again", "state.actedAtPressure = budget.pressure" in monitor)

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}