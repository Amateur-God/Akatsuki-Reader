package ca.mpreg.webgpuviewer.renderer

/**
 * Offline stand-in for the library's GPU operation trace. The diagnostics harness links the app's
 * WebGpuDiagnostics, which reads recentEvents(); the real object uses android.os.Build/Debug/
 * SystemClock and cannot be compiled off-device. No-ops here, so a harness run emits no trace.
 */
object GpuTrace {
    fun mark(label: String) = Unit

    fun noteTexture() = Unit

    fun noteTextureDestroyed() = Unit

    fun textureSummary(): String = "live=0 created=0 destroyed=0"

    fun abiSummary(): String = "abis=stub 64bit=true"

    fun recentEvents(): String = "  (gpu trace stub)"
}
