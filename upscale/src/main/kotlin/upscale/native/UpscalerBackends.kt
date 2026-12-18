package upscale.native

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import upscale.core.BackendPref
import upscale.core.Readiness
import upscale.core.UpscaleException
import upscale.core.UpscaleOutcome
import upscale.core.UpscaleRequest
import upscale.core.UpscaleTarget
import upscale.core.UpscalerBackend
import upscale.core.UpscalerCapabilities
import upscale.core.UpscalerKind
import upscale.model.ResolvedUpscaleModel
import upscale.model.UpscaleModelFormat
import upscale.model.UpscaleModelManager

/**
 * The decode → infer → rescale → encode flow shared by the two native backends. Ported from the
 * old `UpscaleEngine.runNative` body so the guard behavior (no-op skip, output rescale,
 * recycling) stays identical.
 */
internal object BackendOps {

    /** A native-scale inference result plus the source dimensions it came from. */
    data class NativeResult(val bitmap: Bitmap, val sourceWidth: Int, val sourceHeight: Int)

    /**
     * Decodes [bytes], applies the no-op guard against the source size, and runs [infer]. The
     * returned bitmap is owned by the caller; the decoded source is recycled either way.
     */
    fun inferNative(bytes: ByteArray, target: UpscaleTarget, infer: (Bitmap) -> Bitmap?): NativeResult? {
        val bitmap = PageBitmap.decodeBitmap(bytes) ?: return null
        return try {
            val (targetWidth, targetHeight) = SimpleResampler.scaledDimensions(
                bitmap.width,
                bitmap.height,
                target.scale,
            )
            // A request that clamps back onto the source dimensions is a no-op, so skip the load
            // rather than infer the page only to resample it to the size it started at. Reached
            // only when a dimension or pixel cap binds: the policy already rejects factors
            // below ~1.02, so an ordinary 2x/4x request never lands here.
            if (targetWidth == bitmap.width && targetHeight == bitmap.height) return null
            val output = infer(bitmap) ?: return null
            NativeResult(output, bitmap.width, bitmap.height)
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Rescales [result] to the request's target and encodes it, recycling the native bitmap.
     *
     * Kept separate from [inferNative] so download batching can split a stitched native output
     * into pages before each page is rescaled.
     */
    fun encodeFinal(result: NativeResult, target: UpscaleTarget): ByteArray? {
        var scaled: Bitmap? = null
        return try {
            val (targetWidth, targetHeight) = SimpleResampler.scaledDimensions(
                result.sourceWidth,
                result.sourceHeight,
                target.scale,
            )
            scaled = if (result.bitmap.width == targetWidth && result.bitmap.height == targetHeight) {
                result.bitmap
            } else {
                Bitmap.createScaledBitmap(result.bitmap, targetWidth, targetHeight, true)
            }
            PageBitmap.compressForCache(scaled)
        } finally {
            if (scaled !== null && scaled !== result.bitmap) scaled.recycle()
            result.bitmap.recycle()
        }
    }

    fun runInference(bytes: ByteArray, target: UpscaleTarget, infer: (Bitmap) -> Bitmap?): ByteArray? {
        val native = inferNative(bytes, target, infer) ?: return null
        return encodeFinal(native, target)
    }
}

/**
 * Shared base for the two inference backends: session caching keyed on
 * `backend:model:nativeScale`, the one-shared-inference semaphore, and probe-driven readiness.
 *
 * A session whose inference came back empty is evicted: a session that cannot run this model
 * never will (the failure is in the weights, the backend, or the driver, not the page). Left
 * cached, every later page re-pays the session load and re-runs the failing inference; dropped,
 * the next attempt pays the load once and the plan falls through to the next step.
 */
abstract class InferenceBackend(
    protected val modelManager: UpscaleModelManager,
    private val inference: InferenceGate,
) : UpscalerBackend {
    final override val kind: UpscalerKind = UpscalerKind.BYTE
    final override val capabilities: UpscalerCapabilities = UpscalerCapabilities(kind = UpscalerKind.BYTE)

    protected abstract val sessionCacheKeyPrefix: String
    private val sessionLock = Any()

    override suspend fun process(request: UpscaleRequest): UpscaleOutcome {
        val target = request.target
        if (target.isSimple) throw UpscaleException.InputRejected(id, "native backend got simple target")
        val resolved = modelManager.resolvedModelById(target.modelId, format())
            ?: throw UpscaleException.ModelMissing(listOf(target.modelId))
        val sessionKey = "$sessionCacheKeyPrefix:${resolved.id}:${resolved.nativeScale}"
        val start = System.currentTimeMillis()
        val priority = if (request.background) InferencePriority.BACKGROUND else InferencePriority.READER
        val output = inference.withPermit(priority) {
            runInference(resolved, sessionKey, request)
        }
        val elapsed = System.currentTimeMillis() - start
        return when {
            output != null -> UpscaleOutcome.Served(
                bytes = output,
                backendId = id,
                modelId = resolved.id,
                elapsedMs = elapsed,
            )
            else -> throw UpscaleException.InferenceFailed(id, "inference returned nothing for ${resolved.id}")
        }
    }

    protected abstract fun format(): UpscaleModelFormat

    /**
     * Runs the model on one decoded bitmap and returns its native-scale output. Implementations
     * own session acquisition, eviction on failure and any backend-specific tiling; the source
     * bitmap is borrowed, the returned one is owned by the caller.
     */
    protected abstract fun inferNativeBitmap(
        resolved: ResolvedUpscaleModel,
        sessionKey: String,
        target: UpscaleTarget,
        source: Bitmap,
    ): Bitmap?

    private fun runInference(
        resolved: ResolvedUpscaleModel,
        sessionKey: String,
        request: UpscaleRequest,
    ): ByteArray? = BackendOps.runInference(request.sourceBytes, request.target) { source ->
        inferNativeBitmap(resolved, sessionKey, request.target, source)
    }

    /**
     * Runs one native step on an already-stitched bitmap and returns the native-scale result,
     * which the caller owns. Used only by download batching; the reader path always goes through
     * [process]. Shares the same inference gate, session cache and eviction-on-failure rules.
     */
    internal suspend fun processNativeBitmap(
        target: UpscaleTarget,
        source: Bitmap,
        background: Boolean,
    ): Bitmap? {
        val resolved = modelManager.resolvedModelById(target.modelId, format()) ?: return null
        val sessionKey = "$sessionCacheKeyPrefix:${resolved.id}:${resolved.nativeScale}"
        val priority = if (background) InferencePriority.BACKGROUND else InferencePriority.READER
        return inference.withPermit(priority) {
            inferNativeBitmap(resolved, sessionKey, target, source)
        }
    }

    protected fun withSession(key: String, create: () -> AutoCloseable?): AutoCloseable =
        synchronized(sessionLock) {
            cachedSession(key)?.let { return@synchronized it }
            val created = create() ?: throw UpscaleException.BackendUnavailable(
                id,
                "session creation failed for $key",
            )
            storeSession(key, created)
            created
        }

    protected fun evictSession(key: String, session: AutoCloseable) {
        val evicted = synchronized(sessionLock) { removeSession(key)?.let { it === session } } ?: false
        if (evicted) runCatching { session.close() }
    }

    protected abstract fun cachedSession(key: String): AutoCloseable?

    protected abstract fun storeSession(key: String, session: AutoCloseable)

    protected abstract fun removeSession(key: String): AutoCloseable?

    fun clearSessions() {
        synchronized(sessionLock) { clearSessionsLocked() }
    }

    protected abstract fun clearSessionsLocked()
}

/**
 * NCNN inference (Vulkan or CPU), via this module's JNI bridge. Session cache + evict-on-failure
 * semantics ported from the old engine.
 */
class NcnnUpscalerBackend(
    modelManager: UpscaleModelManager,
    inference: InferenceGate,
) : InferenceBackend(modelManager, inference) {

    private val sessions = mutableMapOf<String, NcnnSession>()
    private val _readiness = MutableStateFlow<Readiness>(Readiness.Unavailable("probing"))
    override val readiness: StateFlow<Readiness> = _readiness.asStateFlow()
    override val id: String = "ncnn"
    override val displayName: String = "NCNN (Vulkan/CPU)"
    override val sessionCacheKeyPrefix: String = "ncnn"

    override fun format(): UpscaleModelFormat = UpscaleModelFormat.NCNN

    override fun refreshReadiness() {
        _readiness.value = Readiness.readyIf(
            NcnnUpscaler.isLoaded(),
            "NCNN runtime not available on this ABI/device",
        )
    }

    override fun cachedSession(key: String): AutoCloseable? = sessions[key]

    override fun storeSession(key: String, session: AutoCloseable) {
        (session as? NcnnSession)?.let { sessions[key] = it }
    }

    override fun removeSession(key: String): AutoCloseable? = sessions.remove(key)

    override fun clearSessionsLocked() {
        sessions.values.forEach { runCatching { it.close() } }
        sessions.clear()
    }

    override fun inferNativeBitmap(
        resolved: ResolvedUpscaleModel,
        sessionKey: String,
        target: UpscaleTarget,
        source: Bitmap,
    ): Bitmap? {
        val param = resolved.artifact("param") ?: return null
        val bin = resolved.artifact("bin") ?: return null
        val paramPath = modelManager.fileFor(param).absolutePath
        val binPath = modelManager.fileFor(bin).absolutePath
        val session = withSession(sessionKey) {
            NcnnUpscaler.create(
                paramPath = paramPath,
                binPath = binPath,
                backend = if (target.backend == BackendPref.VULKAN) {
                    NcnnUpscaler.Backend.VULKAN
                } else {
                    NcnnUpscaler.Backend.CPU
                },
                nativeScale = resolved.nativeScale,
                inputOrder = resolved.inputOrder(UpscaleModelFormat.NCNN),
                outputOrder = resolved.outputOrder(UpscaleModelFormat.NCNN),
            )
        }
        session as NcnnSession
        val (nativeWidth, nativeHeight) = SimpleResampler.scaledDimensions(
            source.width,
            source.height,
            resolved.nativeScale.toFloat(),
        )
        val output = session.process(source, nativeWidth, nativeHeight, resolved.tileSize, resolved.padding)
        if (output == null) evictSession(sessionKey, session)
        return output
    }
}

/** ONNX Runtime inference (NNAPI or CPU). */
class OrtUpscalerBackend(
    modelManager: UpscaleModelManager,
    inference: InferenceGate,
    private val probe: DeviceProbe,
) : InferenceBackend(modelManager, inference) {

    private val sessions = mutableMapOf<String, OrtUpscaleSession>()
    private val _readiness = MutableStateFlow<Readiness>(Readiness.Unavailable("probing"))
    override val readiness: StateFlow<Readiness> = _readiness.asStateFlow()
    override val id: String = "ort"
    override val displayName: String = "ONNX Runtime (NPU/CPU)"
    override val sessionCacheKeyPrefix: String = "ort"

    override fun format(): UpscaleModelFormat = UpscaleModelFormat.ONNX

    override fun refreshReadiness() {
        _readiness.value = Readiness.readyIf(
            probe.isOrtRuntimeAvailable(),
            "ONNX Runtime not available on this device",
        )
    }

    override fun cachedSession(key: String): AutoCloseable? = sessions[key]

    override fun storeSession(key: String, session: AutoCloseable) {
        (session as? OrtUpscaleSession)?.let { sessions[key] = it }
    }

    override fun removeSession(key: String): AutoCloseable? = sessions.remove(key)

    override fun clearSessionsLocked() {
        sessions.values.forEach { runCatching { it.close() } }
        sessions.clear()
    }

    override fun inferNativeBitmap(
        resolved: ResolvedUpscaleModel,
        sessionKey: String,
        target: UpscaleTarget,
        source: Bitmap,
    ): Bitmap? {
        val model = resolved.artifact("model") ?: return null
        val modelPath = modelManager.fileFor(model).absolutePath
        val session = withSession(sessionKey) {
            OrtUpscaleSession.open(
                modelPath = modelPath,
                config = OrtUpscaleSession.Config(
                    nativeScale = resolved.nativeScale,
                    tileSize = resolved.tileSize,
                    padding = resolved.padding,
                    inputOrder = resolved.inputOrder(UpscaleModelFormat.ONNX),
                    outputOrder = resolved.outputOrder(UpscaleModelFormat.ONNX),
                ),
                preferNnapi = target.backend == BackendPref.NPU,
            )
        }
        session as OrtUpscaleSession
        val (nativeWidth, nativeHeight) = SimpleResampler.scaledDimensions(
            source.width,
            source.height,
            resolved.nativeScale.toFloat(),
        )
        val output = session.process(source, nativeWidth, nativeHeight)
        if (output == null) evictSession(sessionKey, session)
        return output
    }
}

/** Simple bitmap resample: no models, no inference, always ready. */
class SimpleUpscalerBackend(
    private val inference: InferenceGate,
) : UpscalerBackend {
    override val id: String = "simple"
    override val kind: UpscalerKind = UpscalerKind.BYTE
    override val displayName: String = "Simple resample"
    override val capabilities: UpscalerCapabilities =
        UpscalerCapabilities(kind = UpscalerKind.BYTE, costTier = 3)
    override val readiness: StateFlow<Readiness> =
        MutableStateFlow<Readiness>(Readiness.Ready).asStateFlow()

    override suspend fun process(request: UpscaleRequest): UpscaleOutcome {
        val target = request.target
        val algo = target.simpleAlgo
            ?: throw UpscaleException.InputRejected(id, "simple backend got native target")
        if (SimpleResampler.isNearIdentityScale(target.scale)) {
            return UpscaleOutcome.Passed("near-identity scale")
        }
        val start = System.currentTimeMillis()
        val priority = if (request.background) InferencePriority.BACKGROUND else InferencePriority.READER
        val output = inference.withPermit(priority) {
            val bitmap = PageBitmap.decodeBitmap(request.sourceBytes)
                ?: return@withPermit null
            var scaled: Bitmap? = null
            try {
                if (SimpleResampler.isNearIdentityScale(target.scale)) return@withPermit null
                scaled = SimpleResampler.upscaleBitmapWithAlgo(bitmap, target.scale, algo)
                    ?: return@withPermit null
                PageBitmap.compressForCache(scaled)
            } finally {
                if (scaled !== null && scaled !== bitmap) scaled.recycle()
                bitmap.recycle()
            }
        }
        return when {
            output != null -> UpscaleOutcome.Served(
                bytes = output,
                backendId = id,
                modelId = target.modelId,
                elapsedMs = System.currentTimeMillis() - start,
            )
            else -> throw UpscaleException.InferenceFailed(id, "resample produced nothing")
        }
    }
}
