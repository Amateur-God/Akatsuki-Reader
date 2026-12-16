// Runs the REAL stream-ownership policy (compiled straight from
// app/.../HyoukanWebGpuStreamOwnership.kt) and asserts the handover the reader depends on.
//
// Why this file exists: the reader decoded a page twice over its life - once while the bytes were
// still downloading, once from the finished file - and the whole-file decode refused to start
// while the stream owned the page. A stream that never finished therefore kept the reader on a
// strip of the page, for good. The fix is a deadline on the stream's progress, and the deadline is
// the one rule in this folder where "roughly ten seconds" is a behaviour a reader can see: too
// short and every page is decoded twice, too long and the strip stays on screen.
//
// The policy is deliberately a pure function so it can be asserted here, on a plain JVM, without a
// viewer, a page cache or a decoder.

import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.DecodeOwnership
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.STREAM_PROGRESS_DEADLINE_MS
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.rearmAfterStream
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.resolveDecodeOwnership
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.streamHandoverAllowed
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.streamProgressStalled

private var failures = 0

private fun check(label: String, cond: Boolean) {
    if (!cond) {
        failures++
        println("FAIL: $label")
    } else {
        println("ok: $label")
    }
}

private fun ownership(
    cached: Boolean = true,
    decoded: Boolean = false,
    streaming: Boolean = false,
    nowMs: Long = 0L,
    lastProgressAtMs: Long = 0L,
    sourceReady: Boolean = true,
): DecodeOwnership = resolveDecodeOwnership(
    pageCached = cached,
    decoded = decoded,
    streaming = streaming,
    nowMs = nowMs,
    lastProgressAtMs = lastProgressAtMs,
    sourceReady = sourceReady,
)

fun main() {
    // --- who owns a page ----------------------------------------------------------------------
    check("a cached page with no stream is the whole-file decode's", ownership() == DecodeOwnership.WholeFile)
    check("an evicted page is gone", ownership(cached = false) == DecodeOwnership.Gone)
    check("a decoded page is gone", ownership(decoded = true) == DecodeOwnership.Gone)

    // A stream that is still working keeps the page: taking it over would decode the same file
    // twice and throw the pixels the stream already decoded away.
    check(
        "a fresh stream keeps the page",
        ownership(streaming = true, nowMs = 5_000L, lastProgressAtMs = 4_000L) == DecodeOwnership.StreamOwns,
    )
    check(
        "a stream that has just gone quiet keeps the page",
        ownership(
            streaming = true,
            nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS - 1L,
            lastProgressAtMs = 1_000L,
        ) == DecodeOwnership.StreamOwns,
    )

    // A stream that stopped making progress hands the page over: the whole file is already
    // complete, and waiting for a stream that will never finish is how a page stays a strip.
    check(
        "a stalled stream hands the page over",
        ownership(
            streaming = true,
            nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS,
            lastProgressAtMs = 1_000L,
        ) == DecodeOwnership.WholeFile,
    )
    check(
        "a stream that stalled long ago still hands the page over",
        ownership(
            streaming = true,
            nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS * 100L,
            lastProgressAtMs = 1_000L,
        ) == DecodeOwnership.WholeFile,
    )

    // An incomplete source cannot be decoded twice, so the handover waits for the download.
    check(
        "an incomplete source is never taken over",
        ownership(
            streaming = true,
            nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS * 100L,
            lastProgressAtMs = 1_000L,
            sourceReady = false,
        ) == DecodeOwnership.StreamOwns,
    )

    // --- the deadline itself -------------------------------------------------------------------
    check("no progress timestamp is not a stall", streamProgressStalled(nowMs = 99_999L, lastProgressAtMs = 0L) == false)
    check("progress at this instant is not a stall", streamProgressStalled(nowMs = 1_000L, lastProgressAtMs = 1_000L) == false)
    check(
        "progress one millisecond short of the deadline is not a stall",
        streamProgressStalled(nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS - 1L, lastProgressAtMs = 1_000L) == false,
    )
    check(
        "progress exactly at the deadline is a stall",
        streamProgressStalled(nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS, lastProgressAtMs = 1_000L) == true,
    )
    check(
        "the handover needs a complete source as well as a stall",
        streamHandoverAllowed(
            nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS,
            lastProgressAtMs = 1_000L,
            sourceReady = false,
        ) == false,
    )
    check(
        "the handover allows a stalled stream with a complete source",
        streamHandoverAllowed(
            nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS,
            lastProgressAtMs = 1_000L,
            sourceReady = true,
        ) == true,
    )

    // --- the page goes back on the queue --------------------------------------------------------
    check(
        "a finished stream re-arms the page",
        rearmAfterStream(pageCached = true, decoded = false, sourceReady = true, ownerIdle = true),
    )
    check(
        "a page another decode owns is not re-armed",
        rearmAfterStream(pageCached = true, decoded = false, sourceReady = true, ownerIdle = false) == false,
    )
    check(
        "a decoded page is not re-armed",
        rearmAfterStream(pageCached = true, decoded = true, sourceReady = true, ownerIdle = true) == false,
    )
    check(
        "an evicted page is not re-armed",
        rearmAfterStream(pageCached = false, decoded = false, sourceReady = true, ownerIdle = true) == false,
    )
    check(
        "a page whose source is incomplete is not re-armed",
        rearmAfterStream(pageCached = true, decoded = false, sourceReady = false, ownerIdle = true) == false,
    )

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}
