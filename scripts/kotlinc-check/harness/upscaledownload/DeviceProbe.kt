package upscale.native

/** Offline capability boundary: SIMPLE mode needs no native runtime. Never compiled into the app. */
class DeviceProbe {
    fun isAvailable(): Boolean = false
    fun isVulkanAvailable(): Boolean = false
    fun isNcnnAvailable(): Boolean = false
    fun isNpuAvailable(): Boolean = false
    fun isOrtRuntimeAvailable(): Boolean = false
    fun invalidateCache() = Unit
}

interface InferenceBackend {
    fun clearSessions()
}
