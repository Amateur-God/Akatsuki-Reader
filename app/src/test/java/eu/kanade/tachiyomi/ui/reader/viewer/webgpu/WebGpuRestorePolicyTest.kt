package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class WebGpuRestorePolicyTest {
    @Test
    fun `the saved page wins over a coarser database page`() {
        restoreTargetIndex(requestedPage = 2, storedPage = 7, pageCount = 12) shouldBe 7
    }

    @Test
    fun `a missing or stale saved page falls back safely`() {
        restoreTargetIndex(requestedPage = 2, storedPage = null, pageCount = 12) shouldBe 2
        restoreTargetIndex(requestedPage = 2, storedPage = 99, pageCount = 12) shouldBe 2
        restoreTargetIndex(requestedPage = 99, storedPage = null, pageCount = 12) shouldBe 11
        restoreTargetIndex(requestedPage = 2, storedPage = 7, pageCount = 0) shouldBe -1
    }

    @Test
    fun `the fresh shell moves only when the saved identity differs`() {
        shouldMoveToRestoreTarget(1, 7, 1, 7) shouldBe false
        shouldMoveToRestoreTarget(1, 2, 1, 7) shouldBe true
        shouldMoveToRestoreTarget(1, 7, 2, 7) shouldBe true
        shouldMoveToRestoreTarget(null, null, 1, 7) shouldBe true
    }

    @Test
    fun `continuous restore can use a measured placeholder`() {
        restoreTargetReady(
            continuous = true,
            decoded = false,
            error = false,
            pageWidth = 1080,
            pageHeight = 1920,
        ) shouldBe true
    }

    @Test
    fun `an unmeasured continuous placeholder is not ready`() {
        restoreTargetReady(
            continuous = true,
            decoded = false,
            error = false,
            pageWidth = 0,
            pageHeight = 0,
        ) shouldBe false
    }

    @Test
    fun `decoded and error targets are ready in either viewer`() {
        restoreTargetReady(false, decoded = true, error = false, 0, 0) shouldBe true
        restoreTargetReady(false, decoded = false, error = true, 0, 0) shouldBe true
        restoreTargetReady(true, decoded = true, error = false, 0, 0) shouldBe true
    }

    @Test
    fun `paged zoom still waits for real image geometry`() {
        restoreTargetReady(
            continuous = false,
            decoded = false,
            error = false,
            pageWidth = 1080,
            pageHeight = 1920,
        ) shouldBe false
    }

    @Test
    fun `a completed chapter does not resume from its stored anchor`() {
        shouldRestoreFeaturePosition(chapterRead = true, hasStoredPosition = true) shouldBe false
        shouldRestoreFeaturePosition(chapterRead = false, hasStoredPosition = true) shouldBe true
        shouldRestoreFeaturePosition(chapterRead = false, hasStoredPosition = false) shouldBe false
    }
}
