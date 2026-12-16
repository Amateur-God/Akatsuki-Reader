package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuStreamOwnershipTest {
    @Test
    fun `a page with no stream belongs to the whole-file decode`() {
        resolveDecodeOwnership(
            pageCached = true,
            decoded = false,
            streaming = false,
            nowMs = 1_000L,
            lastProgressAtMs = 0L,
            sourceReady = true,
        ) shouldBe DecodeOwnership.WholeFile
    }

    @Test
    fun `a stream that is making progress keeps the page`() {
        resolveDecodeOwnership(
            pageCached = true,
            decoded = false,
            streaming = true,
            nowMs = 1_000L,
            lastProgressAtMs = 500L,
            sourceReady = true,
        ) shouldBe DecodeOwnership.StreamOwns
    }

    @Test
    fun `a stream that stopped making progress hands the page over`() {
        resolveDecodeOwnership(
            pageCached = true,
            decoded = false,
            streaming = true,
            nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS,
            lastProgressAtMs = 1_000L,
            sourceReady = true,
        ) shouldBe DecodeOwnership.WholeFile
    }

    @Test
    fun `a stream is never taken over before the deadline`() {
        resolveDecodeOwnership(
            pageCached = true,
            decoded = false,
            streaming = true,
            nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS - 1L,
            lastProgressAtMs = 1_000L,
            sourceReady = true,
        ) shouldBe DecodeOwnership.StreamOwns
    }

    @Test
    fun `an incomplete source is never taken over`() {
        resolveDecodeOwnership(
            pageCached = true,
            decoded = false,
            streaming = true,
            nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS * 10L,
            lastProgressAtMs = 1_000L,
            sourceReady = false,
        ) shouldBe DecodeOwnership.StreamOwns
    }

    @Test
    fun `a page that is gone or decoded ends the attempt`() {
        resolveDecodeOwnership(
            pageCached = false,
            decoded = false,
            streaming = false,
            nowMs = 1_000L,
            lastProgressAtMs = 0L,
            sourceReady = true,
        ) shouldBe DecodeOwnership.Gone
        resolveDecodeOwnership(
            pageCached = true,
            decoded = true,
            streaming = false,
            nowMs = 1_000L,
            lastProgressAtMs = 0L,
            sourceReady = true,
        ) shouldBe DecodeOwnership.Gone
    }

    @Test
    fun `a stream that never reported progress is not a stall, but a silent one is`() {
        streamProgressStalled(nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS * 10L, lastProgressAtMs = 0L) shouldBe false
        streamProgressStalled(nowMs = 1_000L, lastProgressAtMs = 1_000L) shouldBe false
        streamProgressStalled(nowMs = 1_000L + STREAM_PROGRESS_DEADLINE_MS, lastProgressAtMs = 1_000L) shouldBe true
    }

    @Test
    fun `the page goes back on the queue only when nothing else owns it`() {
        rearmAfterStream(pageCached = true, decoded = false, sourceReady = true, ownerIdle = true) shouldBe true
        rearmAfterStream(pageCached = true, decoded = false, sourceReady = true, ownerIdle = false) shouldBe false
        rearmAfterStream(pageCached = true, decoded = true, sourceReady = true, ownerIdle = true) shouldBe false
        rearmAfterStream(pageCached = false, decoded = false, sourceReady = true, ownerIdle = true) shouldBe false
        rearmAfterStream(pageCached = true, decoded = false, sourceReady = false, ownerIdle = true) shouldBe false
    }
}
