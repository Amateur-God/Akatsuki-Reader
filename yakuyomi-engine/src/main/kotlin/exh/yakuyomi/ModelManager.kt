package exh.yakuyomi

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import exh.log.xLogW
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import mihon.core.concurrency.AppDispatchersHolder
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * Downloads and tracks the on-device Yakuyomi model packs (detector, OCR, inpaint).
 *
 * Mirrors the upstream engine's lifecycle: fetch the versioned `models.json` manifest,
 * download each missing/mismatched file, and verify its sha256 before committing it into
 * the models directory. See docs at https://github.com/joyeli/yakuyomi-engine (MODELS.md).
 */
@SingleIn(AppScope::class)
@Inject
class ModelManager(
    private val context: Context,
    private val client: OkHttpClient,
    private val prefs: TranslationPreferences? = null,
) {
    enum class State { NOT_INSTALLED, DOWNLOADING, READY, ERROR }

    data class Status(
        val state: State,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val currentFile: String? = null,
        val error: String? = null,
    ) {
        val progress: Float
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    }

    companion object {
        private const val MANIFEST_URL =
            "https://raw.githubusercontent.com/joyeli/yakuyomi-engine/main/models.json"

        /** The app's own record of the manifest it last downloaded; see [loadCachedManifest]. */
        private const val MANIFEST_CACHE_NAME = "yakuyomi_manifest.json"

        private fun sanitizeCustomUrl(raw: String): String {
            val t = raw.trim()
            if (t.isBlank()) return ""
            if (t.length > 2048) return ""
            if (t.contains(" ") || t.contains("..") || t.contains("\n") || t.contains("\r")) return ""
            val lower = t.lowercase()
            if (!lower.startsWith("https://")) return ""
            return try {
                val uri = java.net.URI(t)
                if (uri.scheme != "https") return ""
                if (uri.host.isNullOrBlank()) return ""
                if (uri.host.contains("..")) return ""
                t
            } catch (_: Exception) {
                ""
            }
        }

        // Fallback when the manifest can't be fetched — pinned to models-v3.
        private val FALLBACK_MODELS = EngineModelSet.PINNED

        // PP-OCRv5 recognition. Same 48px CTC strip convention as the bundled int8 model, ~16.6 MB
        // instead of ~43.6 MB, and its 18,385-entry vocabulary ships as an app asset selected by
        // filename. Marked optional so a dead URL costs the upgrade and nothing else: the bundled
        // model remains a complete, working fallback.
        private val PP_OCR_V5 = RemoteModel(
            role = "ocr",
            name = "ppocrv5_rec.onnx",
            url = "https://github.com/PineappleTwilight/hyoukan/releases/download/models-v1/PP-OCRv5_mobile_rec.onnx",
            size = 16559278,
            sha256 = "d253c3cbee6e507828a5271a30ab0ec8ae7c2a99d0cc8e6f844fe380809d22b3",
            optional = true,
        )
    }

    private val json = Json { ignoreUnknownKeys = true }

    private val modelsDir: File = File(context.filesDir, "yakuyomi_models").apply { mkdirs() }
    private val manifestCache: File = File(context.filesDir, MANIFEST_CACHE_NAME)
    private val scope = CoroutineScope(SupervisorJob() + AppDispatchersHolder.get().io)
    private var downloadJob: Job? = null

    private val fallbackModels: List<RemoteModel> = mergeOptionalModels(FALLBACK_MODELS)

    @Volatile
    private var models: List<RemoteModel> = applyCustomModelUrls(fallbackModels)

    private val _status = MutableStateFlow(Status(State.NOT_INSTALLED))
    val status: StateFlow<Status> = _status.asStateFlow()

    init {
        // The installed files are on disk, so the app has to know which files belong to them
        // before it can report their state; the cached manifest is that record.
        loadCachedManifest()
        refresh()
        verifyInBackground()
        // Keep the manifest current without waiting for the user to press download again.
        scope.launch { refreshManifest() }
    }

    /**
     * Restores the model list the app last downloaded.
     *
     * The manifest itself comes from the network, but the *state* has to survive a restart:
     * without this the manager falls back to the pinned list, and a model set the engine
     * cannot load is reported as "missing" even though its files are installed.
     */
    private fun loadCachedManifest() {
        val cached = runCatching {
            json.decodeFromString<ModelManifest>(manifestCache.readText())
        }.getOrNull() ?: return
        val canonical = cached.models.filter { it.name.isNotBlank() && it.size > 0L }
        if (canonical.isEmpty()) return
        models = applyCustomModelUrls(mergeOptionalModels(canonical))
    }

    /** Persists the canonical manifest so the next start knows what is installed. */
    private fun cacheManifest(canonical: List<RemoteModel>) {
        runCatching {
            manifestCache.writeText(json.encodeToString(ModelManifest(version = "cached", models = canonical)))
        }.onFailure { xLogW("Yakuyomi manifest cache write failed: ${it.message}") }
    }

    private fun file(model: RemoteModel): File = File(modelsDir, model.name)

    private fun hasValidSize(model: RemoteModel): Boolean =
        file(model).takeIf { it.exists() }?.length()?.let { it == model.size } == true

    /**
     * Only the required models gate readiness. An optional model that failed to download leaves the
     * reader on the bundled fallback instead of reporting the engine permanently unready.
     */
    fun isReady(): Boolean {
        val required = models.filterNot { it.optional }
        return required.isNotEmpty() && required.all(::hasValidSize)
    }

    /**
     * Re-attaches the app-provided optional models to whichever manifest is active.
     * [refreshManifest] replaces [models] wholesale, so an entry listed in [FALLBACK_MODELS] alone
     * would vanish the first time the remote manifest fetched.
     */
    private fun mergeOptionalModels(base: List<RemoteModel>): List<RemoteModel> =
        if (base.any { it.name == PP_OCR_V5.name }) base else base + PP_OCR_V5

    /**
     * Reconciles a remote manifest with what the bundled engine can actually load — see
     * [EngineModelSet]. The night-reading character segmenters and the newer NCNN OCR the
     * upstream manifest ships are not loadable here, and installing them would leave the OCR
     * stage with no model and the reader with a translation that never appears.
     */
    private fun reconcileWithEngine(remote: List<RemoteModel>): List<RemoteModel> =
        mergeOptionalModels(EngineModelSet.reconcile(remote, FALLBACK_MODELS))

    fun installedBytes(): Long = models.sumOf { model ->
        file(model).takeIf { it.exists() }?.length() ?: 0L
    }

    fun refresh() {
        _status.value = when {
            isReady() -> {
                val bytes = installedBytes()
                Status(State.READY, downloadedBytes = bytes, totalBytes = bytes)
            }
            else -> Status(State.NOT_INSTALLED, downloadedBytes = installedBytes())
        }
    }

    /**
     * Verify each model's sha256 against the manifest. Returns name -> ok.
     */
    fun verify(): Map<String, Boolean> = models.associate { model ->
        model.name to verifyFile(model)
    }

    /**
     * Full sha256 pass over every model file, off the main thread. The size-only [refresh]
     * is fine for instant UI, but the engine's native loaders reject corrupt-but-right-size
     * files — flip to NOT_INSTALLED so the UI never claims READY for files the engine can't
     * load. Runs at startup and after each download (files skipped by [startDownload] are
     * only size-checked there).
     */
    private fun verifyInBackground() {
        scope.launch {
            val required = models.filterNot { it.optional }.map { it.name }.toSet()
            val corrupt = verify().filterKeys { it in required }.filterValues { !it }.keys
            if (corrupt.isNotEmpty()) {
                xLogW("Yakuyomi model files missing/corrupt: $corrupt")
                _status.value = Status(State.NOT_INSTALLED, downloadedBytes = installedBytes())
            } else {
                refresh()
            }
        }
    }

    private fun verifyFile(model: RemoteModel): Boolean {
        val f = file(model)
        if (!f.exists() || f.length() != model.size) return false
        return try {
            sha256(f).equals(model.sha256, ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Downloads any missing or unverifiable model files.
     *
     * @param force when true, wipes the existing model files first so a full re-download
     *   happens even when every file currently verifies (the "Redownload" action).
     */
    fun startDownload(force: Boolean = false) {
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            if (force) clearModelFiles()
            refreshManifest()
            val toFetch = models.filterNot(::verifyFile)
            if (toFetch.isEmpty()) {
                refresh()
                verifyInBackground()
                return@launch
            }

            val total = toFetch.sumOf { it.size }
            // Count only bytes fetched this run; installedBytes() double-counts verified files.
            var completed = 0L
            _status.value = Status(State.DOWNLOADING, completed, total)

            // Each model is attempted independently: one unreachable URL must not abandon the
            // files queued behind it, which is what a single try around the loop would do.
            val failedRequired = mutableListOf<String>()
            val failedOptional = mutableListOf<String>()
            for (model in toFetch) {
                if (!isActive) return@launch
                _status.value = _status.value.copy(currentFile = model.name)
                try {
                    downloadAndVerify(model) { delta ->
                        completed += delta
                        _status.value = _status.value.copy(downloadedBytes = completed, totalBytes = total)
                    }
                } catch (e: CancellationException) {
                    refresh()
                    return@launch
                } catch (e: Exception) {
                    val reason = "${model.name}: ${e.message ?: "Unknown error"}"
                    if (model.optional) failedOptional += reason else failedRequired += reason
                }
            }
            if (failedOptional.isNotEmpty()) {
                xLogW("Yakuyomi optional models unavailable, continuing without them: $failedOptional")
            }
            refresh()
            verifyInBackground()
            if (failedRequired.isNotEmpty()) {
                _status.value = Status(State.ERROR, completed, total, error = failedRequired.joinToString("; "))
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        refresh()
    }

    fun clearModels() {
        downloadJob?.cancel()
        downloadJob = null
        clearModelFiles()
        refresh()
    }

    private fun clearModelFiles() {
        try {
            models.forEach { model ->
                file(model).delete()
                File(modelsDir, "${model.name}.tmp").delete()
            }
        } catch (_: Exception) {
        }
    }

    private suspend fun refreshManifest() {
        val customManifest = prefs?.let { sanitizeCustomUrl(it.modelManifestUrl().get()) } ?: ""
        val manifestUrl = customManifest.ifBlank { MANIFEST_URL }
        val reqClient = client.newBuilder()
            .callTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        repeat(2) { attempt ->
            try {
                val request = Request.Builder().url(manifestUrl).get().build()
                reqClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return
                    val body = resp.body.string().take(200_000)
                    if (body.isBlank()) return
                    val manifest = json.decodeFromString<ModelManifest>(body)
                    if (manifest.models.isNotEmpty() && manifest.models.size < 20) {
                        val valid = manifest.models.filter { it.name.isNotBlank() && it.url.startsWith("https://") && it.size in 1024..500_000_000L && it.sha256.length == 64 }
                        if (valid.size == manifest.models.size) {
                            val canonical = reconcileWithEngine(valid)
                            cacheManifest(canonical)
                            models = applyCustomModelUrls(canonical)
                            refresh()
                        }
                    }
                }
                return
            } catch (_: Exception) {
                if (attempt == 0) kotlinx.coroutines.delay(500)
            }
        }
        // The remote manifest is optional: the cached copy (or the pinned list) stays active.
    }

    private fun applyCustomModelUrls(base: List<RemoteModel>): List<RemoteModel> {
        val p = prefs ?: return base
        val ocrUrl = sanitizeCustomUrl(p.customOcrModelUrl().get())
        val inpainterUrl = sanitizeCustomUrl(p.customInpainterModelUrl().get())
        val detectorUrl = sanitizeCustomUrl(p.customDetectorModelUrl().get())
        if (ocrUrl.isBlank() && inpainterUrl.isBlank() && detectorUrl.isBlank()) return base
        return base.map { model ->
            when (model.role) {
                "ocr" -> if (ocrUrl.isNotBlank() && model.name == "ocr_int8.onnx") model.copy(url = ocrUrl) else model
                "inpainter" -> if (inpainterUrl.isNotBlank()) {
                    when {
                        model.name == "mit_aot_fixed512.ncnn.param" && inpainterUrl.endsWith(".param") -> model.copy(url = inpainterUrl)
                        model.name == "mit_aot_fixed512.ncnn.bin" && inpainterUrl.endsWith(".bin") -> model.copy(url = inpainterUrl)
                        model.name == "mit_aot_fixed512.ncnn.param" && inpainterUrl.endsWith(".bin") -> model
                        model.name == "mit_aot_fixed512.ncnn.bin" && inpainterUrl.endsWith(".param") -> model
                        inpainterUrl.endsWith(".param") || inpainterUrl.endsWith(".bin") -> model
                        else -> model
                    }
                } else {
                    model
                }
                "detector" -> if (detectorUrl.isNotBlank()) {
                    when {
                        model.name == "dbnet_detect.ncnn.param" && detectorUrl.endsWith(".param") -> model.copy(url = detectorUrl)
                        model.name == "dbnet_detect.ncnn.bin" && detectorUrl.endsWith(".bin") -> model.copy(url = detectorUrl)
                        model.name == "dbnet_detect.ncnn.param" && detectorUrl.endsWith(".bin") -> model
                        model.name == "dbnet_detect.ncnn.bin" && detectorUrl.endsWith(".param") -> model
                        detectorUrl.endsWith(".param") || detectorUrl.endsWith(".bin") -> model
                        else -> model
                    }
                } else {
                    model
                }
                else -> model
            }
        }
    }

    fun customUrlsActive(): Boolean {
        val p = prefs ?: return false
        return sanitizeCustomUrl(p.modelManifestUrl().get()).isNotBlank() ||
            sanitizeCustomUrl(p.customOcrModelUrl().get()).isNotBlank() ||
            sanitizeCustomUrl(p.customInpainterModelUrl().get()).isNotBlank() ||
            sanitizeCustomUrl(p.customDetectorModelUrl().get()).isNotBlank()
    }

    /**
     * True when a usable custom OCR model URL is set. The multilingual add-on must not
     * outrank that model by file name, or the custom model downloads and is never used.
     * Same sanitisation as [applyCustomModelUrls], so an unusable URL changes nothing.
     */
    fun customOcrActive(): Boolean =
        sanitizeCustomUrl(prefs?.customOcrModelUrl()?.get().orEmpty()).isNotBlank()

    // KMK -->
    /**
     * True when the optional multilingual OCR add-on ([PP_OCR_V5], English + more) is present and
     * complete. Size-only, like [isReady]/[refresh] — the full sha256 pass happens in
     * [verifyInBackground] and must never run on the settings screen's UI thread. The bundled int8
     * OCR alone reads Japanese and Chinese, so settings surfaces this row for the upgrade.
     */
    fun isMultilingualOcrInstalled(): Boolean =
        models.firstOrNull { it.optional && it.role == "ocr" }?.let(::hasValidSize) == true
    // KMK <--

    private fun downloadAndVerify(model: RemoteModel, onBytes: (Long) -> Unit) {
        if (model.name.contains("..") || model.name.contains("/")) throw IllegalStateException("Invalid model name")
        if (!model.url.startsWith("https://")) throw IllegalStateException("Invalid model URL")
        val dlClient = client.newBuilder()
            .callTimeout(0, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val request = Request.Builder().url(model.url).get().build()
        dlClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} for ${model.name}")
            val contentLen = resp.header("Content-Length")?.toLongOrNull()
            if (contentLen != null && contentLen != model.size) throw IllegalStateException("Content-Length mismatch for ${model.name}")
            val body = resp.body
            val tmp = File(modelsDir, "${model.name}.tmp")
            var totalRead = 0L
            body.byteStream().use { input ->
                tmp.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        totalRead += read
                        if (totalRead > model.size + 1024 * 1024) throw IllegalStateException("Download exceeded expected size for ${model.name}")
                        output.write(buf, 0, read)
                        onBytes(read.toLong())
                    }
                    output.flush()
                }
            }
            if (tmp.length() != model.size) {
                tmp.delete()
                throw IllegalStateException("Size mismatch for ${model.name} (got ${tmp.length()}, expected ${model.size})")
            }
            if (!sha256(tmp).equals(model.sha256, ignoreCase = true)) {
                tmp.delete()
                throw IllegalStateException("sha256 mismatch for ${model.name}")
            }
            val target = file(model)
            if (target.exists() && !target.delete()) throw IllegalStateException("Cannot replace ${model.name}")
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
