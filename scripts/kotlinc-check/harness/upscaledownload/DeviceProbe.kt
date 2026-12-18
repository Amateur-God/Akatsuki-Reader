package upscale.native

import android.graphics.Bitmap
import upscale.core.UpscaleTarget

/** Offline capability boundary: SIMPLE mode needs no native runtime. Never compiled into the app. */
class DeviceProbe {
    fun isAvailable(): Boolean = false
    fun isVulkanAvailable(): Boolean = false
    fun isNcnnAvailable(): Boolean = false
    fun isNpuAvailable(): Boolean = false
    fun isOrtRuntimeAvailable(): Boolean = false
    fun invalidateCache() = Unit
}

/**
 * The native bitmap seam the controller's download batching reaches; a real session lives in
 * the app, never here. Never compiled into the app.
 */
interface InferenceBackend {
    fun clearSessions()

    suspend fun processNativeBitmap(target: UpscaleTarget, source: Bitmap, background: Boolean): Bitmap?
}
