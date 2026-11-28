package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * The adoption gate for a finished page upload.
 *
 * The regression this pins is the 2026-11-28 PowerVR session: the swapchain ladder rebuilt the
 * GPU device mid-decode, and every page after that logged
 * `WebGPU device generation mismatch: page=0, old generation=0, current=1; resetting.` The "old
 * generation" was not an old device - it was the page shell's never-adopted default. Pages
 * uploaded to the replacement device were rejected exactly like pages from the retired one, so
 * the reader stayed blank for the session.
 *
 * The rule now samples `WebGpuRenderer.deviceGeneration` around the upload, which makes the
 * generation a fact about the textures rather than a value the page has not learned yet.
 */
@Execution(ExecutionMode.CONCURRENT)
class WebGpuUploadGenerationTest {

    @Test
    fun `an upload that stayed on one device is adopted`() {
        uploadIsOnCurrentDevice(
            generationBeforeUpload = 3,
            generationAfterUpload = 3,
            currentGeneration = 3,
        ) shouldBe true
    }

    @Test
    fun `generation zero is the first device, not a sentinel`() {
        uploadIsOnCurrentDevice(
            generationBeforeUpload = 0,
            generationAfterUpload = 0,
            currentGeneration = 0,
        ) shouldBe true
    }

    @Test
    fun `a page decoded after a rebuild is adopted on the replacement device`() {
        uploadIsOnCurrentDevice(
            generationBeforeUpload = 1,
            generationAfterUpload = 1,
            currentGeneration = 1,
        ) shouldBe true
    }

    @Test
    fun `a texture from a retired device is rejected`() {
        uploadIsOnCurrentDevice(
            generationBeforeUpload = 0,
            generationAfterUpload = 0,
            currentGeneration = 1,
        ) shouldBe false
    }

    @Test
    fun `a rebuild that landed during the upload is rejected even when it ends current`() {
        uploadIsOnCurrentDevice(
            generationBeforeUpload = 2,
            generationAfterUpload = 3,
            currentGeneration = 3,
        ) shouldBe false
    }

    @Test
    fun `a rebuild during the upload is rejected when a later rebuild also ran`() {
        uploadIsOnCurrentDevice(
            generationBeforeUpload = 2,
            generationAfterUpload = 3,
            currentGeneration = 4,
        ) shouldBe false
    }

    @Test
    fun `the comparison is exact, never an ordering`() {
        uploadIsOnCurrentDevice(
            generationBeforeUpload = 5,
            generationAfterUpload = 5,
            currentGeneration = 4,
        ) shouldBe false
    }

    @Test
    fun `the old page-default comparison is what rejected a live page`() {
        // The exact shape of the old gate: a page field that had never been stamped (0) against a
        // counter that had already moved (1). It reads as "stale" for a page that is not stale.
        val pageDefault = 0L
        val viewerCounterAfterRebuild = 1L
        (pageDefault != viewerCounterAfterRebuild) shouldBe true

        // The replacement rule answers about the upload, which saw the live device.
        uploadIsOnCurrentDevice(
            generationBeforeUpload = viewerCounterAfterRebuild,
            generationAfterUpload = viewerCounterAfterRebuild,
            currentGeneration = viewerCounterAfterRebuild,
        ) shouldBe true
    }
}
