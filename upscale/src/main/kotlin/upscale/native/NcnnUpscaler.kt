package upscale.native

import android.graphics.Bitmap
import android.os.Build
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import upscale.policy.upscaleNativeWorkerThreads
import kotlin.jvm.JvmName

/** ARM/Vulkan is optional; x86 keeps the bitmap fallback available. */
internal fun supportsNativeUpscalerAbi(): Boolean =
    Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "armeabi-v7a" }

/**
 * Thin lifecycle wrapper around the NCNN upscaler JNI library. The native bridge lives in this
 * module (`upscale/src/main/cpp`); the JNI symbols are `Java_upscale_native_NcnnUpscaler_*`.
 */
object NcnnUpscaler {
    private const val LIBRARY_NAME = "upscale_ncnn"

    @Volatile
    private var loaded = false
    private val loadLock = Any()

    fun isLoaded(): Boolean {
        if (loaded) return true
        return synchronized(loadLock) {
            if (loaded) return@synchronized true
            loaded = runCatching {
                System.loadLibrary(LIBRARY_NAME)
                true
            }.getOrDefault(false)
            loaded
        }
    }

    fun gpuCount(): Int {
        if (!isLoaded()) return 0
        return runCatching { nativeGpuCount() }.getOrDefault(0)
    }

    fun create(
        paramPath: String,
        binPath: String,
        backend: Backend,
        nativeScale: Int,
        inputOrder: Int,
        outputOrder: Int,
    ): NcnnSession? {
        if (!isLoaded()) return null
        val handle = runCatching {
            nativeCreate(
                paramPath = paramPath,
                binPath = binPath,
                backend = backend.nativeId,
                nativeScale = nativeScale,
                inputOrder = inputOrder,
                outputOrder = outputOrder,
                threads = upscaleNativeWorkerThreads(Runtime.getRuntime().availableProcessors()),
            )
        }.getOrDefault(0L)
        return if (handle == 0L) null else NcnnSession(handle)
    }

    enum class Backend(val nativeId: Int) {
        CPU(0),
        VULKAN(1),
    }

    private external fun nativeGpuCount(): Int

    private external fun nativeCreate(
        paramPath: String,
        binPath: String,
        backend: Int,
        nativeScale: Int,
        inputOrder: Int,
        outputOrder: Int,
        threads: Int,
    ): Long

    @JvmName("nativeProcess")
    internal external fun nativeProcess(
        handle: Long,
        inputPixels: IntArray,
        width: Int,
        height: Int,
        targetWidth: Int,
        targetHeight: Int,
        tileSize: Int,
        padding: Int,
        outputPixels: IntArray,
    ): Int

    @JvmName("nativeDestroy")
    internal external fun nativeDestroy(handle: Long)
}

class NcnnSession internal constructor(
    private var handle: Long,
) : AutoCloseable {
    fun process(
        bitmap: Bitmap,
        targetWidth: Int,
        targetHeight: Int,
        tileSize: Int,
        padding: Int,
    ): Bitmap? {
        if (handle == 0L || bitmap.isRecycled || targetWidth <= 0 || targetHeight <= 0) return null
        val source = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        } ?: return null
        return try {
            val input = IntArray(source.width * source.height)
            source.getPixels(input, 0, source.width, 0, 0, source.width, source.height)
            val output = IntArray(targetWidth * targetHeight)
            val result = NcnnUpscaler.nativeProcess(
                handle = handle,
                inputPixels = input,
                width = source.width,
                height = source.height,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                tileSize = tileSize,
                padding = padding,
                outputPixels = output,
            )
            if (result != 0) {
                logcat(LogPriority.WARN) {
                    "NCNN nativeProcess failed code=$result " +
                        "src=${source.width}x${source.height} target=${targetWidth}x$targetHeight " +
                        "tile=${tileSize}px padding=$padding"
                }
                null
            } else {
                Bitmap.createBitmap(output, targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
            }
        } catch (t: Throwable) {
            logcat(LogPriority.WARN) {
                "NCNN inference threw: ${t::class.simpleName}: ${t.message}"
            }
            null
        } finally {
            if (source !== bitmap) source.recycle()
        }
    }

    override fun close() {
        val old = handle
        handle = 0L
        if (old != 0L) runCatching { NcnnUpscaler.nativeDestroy(old) }
    }
}
