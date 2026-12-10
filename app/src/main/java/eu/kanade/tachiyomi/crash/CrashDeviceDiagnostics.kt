package eu.kanade.tachiyomi.crash

/**
 * Native-side details that Android's own tombstone carries but the in-app dump historically did
 * not. Kept Android-free so the report format is directly testable off-device.
 */
internal data class CrashDeviceDiagnostics(
    val board: String = "unknown",
    val supportedAbis: List<String> = emptyList(),
    val nativeHeapAllocatedBytes: Long = -1L,
    val nativeHeapFreeBytes: Long = -1L,
) {
    fun render(): String {
        val abis = supportedAbis.filter { it.isNotBlank() }
        val nativeHeap = if (nativeHeapAllocatedBytes >= 0L && nativeHeapFreeBytes >= 0L) {
            "${nativeHeapAllocatedBytes / MIB}MB allocated / ${nativeHeapFreeBytes / MIB}MB free"
        } else {
            "unknown"
        }
        return buildList {
            add("Device board: ${board.ifBlank { "unknown" }}")
            add("Supported ABIs: ${abis.ifEmpty { listOf("unknown") }.joinToString()}")
            add("64-bit process: ${abis.any { it.contains("64") }}")
            add("Native heap: $nativeHeap")
        }.joinToString("\n")
    }

    private companion object {
        const val MIB = 1024L * 1024L
    }
}
