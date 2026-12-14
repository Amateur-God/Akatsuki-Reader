package upscale

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import upscale.core.ReaderKind
import upscale.core.Readiness
import upscale.core.UpscaleOutcome
import upscale.core.UpscaleRequest
import upscale.core.UpscalerBackend
import upscale.core.UpscalerCapabilities
import upscale.core.UpscalerKind
import upscale.model.UpscaleModelManager
import upscale.native.DeviceProbe
import upscale.policy.UpscaleConfig
import upscale.status.UpscaleStatusHub
import upscale.store.UpscalePageCache
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

@Execution(ExecutionMode.CONCURRENT)
class UpscaleControllerConcurrencyTest {

    @Test
    fun `prefetch does not fetch or infer when the manga opts out`() = runTest {
        val fixture = ControllerFixture(this, mangaOverride = false)

        fixture.controller.prefetch(
            mangaId = 1L,
            chapterId = 2L,
            pageIndex = 0,
            depth = 2,
            providers = mapOf(
                1 to fixture.provider,
                2 to fixture.provider,
            ),
        )
        advanceUntilIdle()

        fixture.providerCalls.get() shouldBe 0
        fixture.backend.calls.shouldBeEmpty()
    }

    @Test
    fun `a failed shared computation is removed so the next call can retry`() = runTest {
        val fixture = ControllerFixture(this, mangaOverride = true)
        val bytes = byteArrayOf(7, 8, 9)
        fixture.backend.failures = 1

        fixture.controller.upscaleDisplayBytes(1L, 2L, 1, bytes, ReaderKind.WEBGPU) shouldBe null
        fixture.controller.upscaleDisplayBytes(1L, 2L, 1, bytes, ReaderKind.WEBGPU) shouldBe bytes
        fixture.backend.calls shouldBe listOf(1, 1)
    }

    @Test
    fun `display and prefetch share one in-flight computation for the same page`() = runTest {
        val fixture = ControllerFixture(this, mangaOverride = true, gated = true)
        val bytes = byteArrayOf(7, 8, 9)
        val display = async {
            fixture.controller.upscaleDisplayBytes(1L, 2L, 1, bytes, ReaderKind.WEBGPU)
        }
        runCurrent()
        fixture.backend.calls shouldBe listOf(1)

        fixture.controller.prefetch(
            mangaId = 1L,
            chapterId = 2L,
            pageIndex = 0,
            depth = 1,
            providers = mapOf(1 to { bytes }),
        )
        runCurrent()
        fixture.backend.calls shouldBe listOf(1)

        fixture.gate.complete(Unit)
        advanceUntilIdle()

        display.await() shouldBe bytes
        fixture.backend.calls shouldBe listOf(1)
    }

    @Test
    fun `download upscaling bypasses cache reads and writes without disabling reader caching`() = runTest {
        val fixture = ControllerFixture(this, mangaOverride = true)
        val bytes = byteArrayOf(7, 8, 9)
        fixture.controller.upscaleDisplayBytes(1L, 2L, 1, bytes, ReaderKind.PAGER) shouldBe bytes
        fixture.backend.calls.clear()
        val readerCacheReads = fixture.cacheReads.get()
        val readerCacheWrites = fixture.cacheWrites.get()

        fixture.controller.upscaleDisplayBytes(1L, 2L, 1, bytes, ReaderKind.DOWNLOAD) shouldBe bytes

        fixture.backend.calls shouldBe listOf(1)
        fixture.cacheReads.get() shouldBe readerCacheReads
        fixture.cacheWrites.get() shouldBe readerCacheWrites
        fixture.controller.upscaleDisplayBytes(1L, 2L, 1, bytes, ReaderKind.PAGER) shouldBe bytes
        fixture.backend.calls shouldBe listOf(1)
    }

    @Test
    fun `cancelling reader work does not cancel a download upscale with the same key`() = runTest {
        val fixture = ControllerFixture(this, mangaOverride = true, gated = true)
        val bytes = byteArrayOf(7, 8, 9)
        val reader = async {
            fixture.controller.upscaleDisplayBytes(1L, 2L, 1, bytes, ReaderKind.PAGER)
        }
        runCurrent()
        fixture.backend.calls shouldBe listOf(1)

        val download = async {
            fixture.controller.upscaleDisplayBytes(1L, 2L, 1, bytes, ReaderKind.DOWNLOAD)
        }
        runCurrent()
        fixture.backend.calls shouldBe listOf(1, 1)

        reader.cancel()
        fixture.gate.complete(Unit)
        download.await() shouldBe bytes
        fixture.backend.calls shouldBe listOf(1, 1)
    }
}

private class ControllerFixture(
    scope: CoroutineScope,
    mangaOverride: Boolean?,
    gated: Boolean = false,
) {
    private val cached = ConcurrentHashMap<String, ByteArray>()
    private val config = UpscaleConfig(
        enabled = true,
        mode = upscale.core.UpscaleMode.SIMPLE,
        defaultForNewEntries = true,
        perMangaOverride = { mangaOverride },
    )
    private val configSource = object : UpscaleConfigSource {
        override fun current(): UpscaleConfig = config
        override suspend fun overrideForManga(mangaId: Long): Boolean? = null
    }
    val cacheReads = AtomicInteger(0)
    val cacheWrites = AtomicInteger(0)
    private val cache = mockk<UpscalePageCache>().also { cache ->
        every { cache.getCached(any()) } answers {
            cacheReads.incrementAndGet()
            cached[firstArg()]
        }
        every { cache.putCached(any(), any()) } answers {
            cached[firstArg()] = secondArg()
            cacheWrites.incrementAndGet()
            Unit
        }
    }
    private val probe = mockk<DeviceProbe>().also { probe ->
        every { probe.isAvailable() } returns false
        every { probe.isVulkanAvailable() } returns false
        every { probe.isNpuAvailable() } returns false
        every { probe.isNcnnAvailable() } returns false
        every { probe.isOrtRuntimeAvailable() } returns false
    }
    private val models = mockk<UpscaleModelManager>(relaxed = true)

    val gate = CompletableDeferred<Unit>().apply { if (!gated) complete(Unit) }
    val backend = BlockingBackend(gate)
    val providerCalls = AtomicInteger(0)
    val provider: suspend () -> ByteArray? = {
        providerCalls.incrementAndGet()
        byteArrayOf(7, 8, 9)
    }
    val controller = UpscaleController(
        scope = scope,
        configSource = configSource,
        cache = cache,
        models = models,
        probe = probe,
        status = UpscaleStatusHub(),
        byteBackends = listOf(backend),
    )
}

private class BlockingBackend(
    private val gate: CompletableDeferred<Unit>,
) : UpscalerBackend {
    private val inference = Semaphore(1)
    val calls = mutableListOf<Int>()
    var failures = 0

    override val id: String = "simple"
    override val kind: UpscalerKind = UpscalerKind.BYTE
    override val displayName: String = "Blocking test backend"
    override val capabilities = UpscalerCapabilities(kind = UpscalerKind.BYTE)
    override val readiness = MutableStateFlow<Readiness>(Readiness.Ready)

    override suspend fun process(request: UpscaleRequest): UpscaleOutcome {
        calls += request.pageIndex
        return inference.withPermit {
            gate.await()
            if (failures > 0) {
                failures--
                throw java.io.IOException("injected inference failure")
            }
            UpscaleOutcome.Served(
                bytes = request.sourceBytes,
                backendId = id,
                modelId = request.target.modelId,
                elapsedMs = 1L,
            )
        }
    }
}
