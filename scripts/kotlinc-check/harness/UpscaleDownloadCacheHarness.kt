import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import upscale.UpscaleConfigSource
import upscale.UpscaleController
import upscale.core.ReaderKind
import upscale.core.Readiness
import upscale.core.UpscaleMode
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
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

private val failures = mutableListOf<String>()

/** Regression: durable download upscaling must not depend on the reader cache or its in-flight work. */
fun main() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
        runBlocking {
            cacheReadAndWriteScenario(scope)
            readerCancellationScenario(scope)
        }
    } finally {
        scope.cancel()
    }
    if (failures.isNotEmpty()) kotlin.system.exitProcess(1)
    println("ok: download-time upscaling bypasses reader cache reads, writes, and in-flight sharing")
}

private suspend fun cacheReadAndWriteScenario(scope: CoroutineScope) {
    val root = Files.createTempDirectory("upscale-download-cache").toFile()
    try {
        val cache = UpscalePageCache(root)
        val backend = RecordingBackend()
        val controller = controller(scope, cache, backend)
        val source = imageBytes(1)

        val readerOutput = controller.upscaleDisplayBytes(1L, 2L, 0, source, ReaderKind.PAGER)
        check("reader primes the page cache", readerOutput != null && backend.calls == 1)
        check("reader cache contains its result", cache.fileCount() == 1)

        val downloadOutput = controller.upscaleDisplayBytes(1L, 2L, 0, source, ReaderKind.DOWNLOAD)
        check("download inference runs instead of stopping at a cache hit", backend.calls == 2)
        check(
            "download receives fresh inference rather than cached reader bytes",
            downloadOutput != null && !downloadOutput.contentEquals(readerOutput),
        )
        check(
            "download does not overwrite the reader cache",
            cache.fileCount() == 1 && controller.upscaleDisplayBytes(
                1L,
                2L,
                0,
                source,
                ReaderKind.PAGER,
            ).contentEquals(readerOutput),
        )
        check("ordinary reader cache hits remain enabled", backend.calls == 2)
    } finally {
        root.deleteRecursively()
    }
}

private suspend fun readerCancellationScenario(scope: CoroutineScope) {
    val root = Files.createTempDirectory("upscale-download-inflight").toFile()
    val gate = CompletableDeferred<Unit>()
    try {
        val backend = RecordingBackend(gate)
        val controller = controller(scope, UpscalePageCache(root), backend)
        val source = imageBytes(2)
        val reader = scope.async {
            controller.upscaleDisplayBytes(1L, 2L, 0, source, ReaderKind.PAGER)
        }
        withTimeout(1_000) {
            while (backend.calls < 1) delay(5)
        }

        val download = scope.async {
            controller.upscaleDisplayBytes(1L, 2L, 0, source, ReaderKind.DOWNLOAD)
        }
        withTimeoutOrNull(1_000) {
            while (backend.calls < 2) delay(5)
        }
        check("download starts independent inference instead of joining reader work", backend.calls == 2)

        reader.cancel()
        gate.complete(Unit)
        val output = runCatching { download.await() }.getOrNull()
        check("cancelling reader work does not stop the download upscale", output != null)
        check("download survives with its own completed inference", backend.calls == 2)
    } finally {
        gate.complete(Unit)
        root.deleteRecursively()
    }
}

private fun controller(
    scope: CoroutineScope,
    cache: UpscalePageCache,
    backend: RecordingBackend,
) = UpscaleController(
    scope = scope,
    configSource = DownloadCacheConfigSource(),
    cache = cache,
    models = UpscaleModelManager(),
    probe = DeviceProbe(),
    status = UpscaleStatusHub(),
    byteBackends = listOf(backend),
)

private fun check(name: String, condition: Boolean) {
    if (!condition) {
        failures += name
        System.err.println("FAIL: $name")
    }
}

private class DownloadCacheConfigSource : UpscaleConfigSource {
    private val config = UpscaleConfig(
        enabled = true,
        mode = UpscaleMode.SIMPLE,
        defaultForNewEntries = true,
        perMangaOverride = { true },
    )

    override fun current(): UpscaleConfig = config

    override suspend fun overrideForManga(mangaId: Long): Boolean? = null
}

private class RecordingBackend(
    private val gate: CompletableDeferred<Unit>? = null,
) : UpscalerBackend {
    private val callCount = AtomicInteger()
    val calls: Int get() = callCount.get()

    override val id = "simple"
    override val kind = UpscalerKind.BYTE
    override val displayName = "Recording backend"
    override val capabilities = UpscalerCapabilities(kind = UpscalerKind.BYTE)
    override val readiness = MutableStateFlow<Readiness>(Readiness.Ready)

    override suspend fun process(request: UpscaleRequest): UpscaleOutcome {
        val call = callCount.incrementAndGet()
        gate?.await()
        return UpscaleOutcome.Served(
            bytes = imageBytes(100 + call),
            backendId = id,
            modelId = request.target.modelId,
            elapsedMs = 1L,
        )
    }
}

private fun imageBytes(marker: Int): ByteArray = ByteArray(64) { marker.toByte() }.also {
    it[0] = 0xFF.toByte()
    it[1] = 0xD8.toByte()
    it[2] = 0xFF.toByte()
}
