package mihon.data.extension.service

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import mihon.data.extension.model.NetworkExtensionStore
import mihon.data.extension.model.NetworkLegacyExtension
import mihon.data.extension.model.NetworkLegacyExtensionRepo
import mihon.data.extension.model.toAvailableExtensions
import mihon.domain.extension.model.ExtensionStore
import okhttp3.Response
import okio.BufferedSource
import okio.buffer
import okio.gzip
import tachiyomi.core.common.util.system.logcat
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

@Inject
@SingleIn(AppScope::class)
class ExtensionStoreService(
    private val network: NetworkHelper,
    private val json: Json,
    private val protoBuf: ProtoBuf,
) {
    suspend fun fetch(indexUrl: String): Result<ExtensionStore> {
        var updatedIndexUrl: String = indexUrl
        return try {
            // KMK -->
            val store = network.client.newCall(GET(updatedIndexUrl)).awaitSuccess().use { response ->
                val source = response.bodySource()
                // KMK <--
                val networkStore = when (source.peek().readByte()) {
                    // "[..."
                    0x5B.toByte() -> run {
                        if (!indexUrl.endsWith("/index.min.json")) {
                            throw IllegalArgumentException("Provided legacy store url is not valid")
                        }
                        updatedIndexUrl = indexUrl.replace("/index.min.json", "/repo.json")
                        network.client.newCall(GET(updatedIndexUrl)).awaitSuccess().use {
                            json.decodeFromBufferedSource<NetworkLegacyExtensionRepo>(it.bodySource())
                        }
                    }
                    // "{..."
                    0x7B.toByte() -> try {
                        json.decodeFromBufferedSource<NetworkLegacyExtensionRepo>(source.peek())
                        // KMK -->
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        // KMK <--
                        json.decodeFromBufferedSource<NetworkExtensionStore>(source)
                    }
                    else -> protoBuf.decodeFromByteArray<NetworkExtensionStore>(
                        source.readBoundedByteArray(MAX_DECOMPRESSED_BYTES),
                    )
                }

                if (networkStore is NetworkLegacyExtensionRepo && networkStore.indexV2 != null) {
                    return fetch(networkStore.indexV2)
                }

                networkStore.toExtensionStore(updatedIndexUrl)
            }
            Result.success(store)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) {
                "Failed to add extension store '$updatedIndexUrl'"
            }
            Result.failure(e)
        }
    }

    suspend fun getExtensions(store: ExtensionStore): Result<List<Extension.Available>> {
        return try {
            val extensions = if (store.extensionListUrl != null) {
                // KMK -->
                network.client.newCall(GET(store.extensionListUrl!!)).awaitSuccess().use { response ->
                    val source = response.bodySource()
                    // KMK <--
                    when (source.peek().readByte()) {
                        // "{..."
                        0x7B.toByte() -> json.decodeFromBufferedSource<NetworkExtensionStore.ExtensionList>(source)
                        else -> protoBuf.decodeFromByteArray<NetworkExtensionStore.ExtensionList>(
                            source.readBoundedByteArray(MAX_DECOMPRESSED_BYTES),
                        )
                    }
                        .toAvailableExtensions(store)
                }
            } else if (!store.isLegacy) {
                // KMK -->
                network.client.newCall(GET(store.indexUrl)).awaitSuccess().use { response ->
                    val source = response.bodySource()
                    // KMK <--
                    when (source.peek().readByte()) {
                        // "{..."
                        0x7B.toByte() -> json.decodeFromBufferedSource<NetworkExtensionStore>(source)
                        else -> protoBuf.decodeFromByteArray<NetworkExtensionStore>(
                            source.readBoundedByteArray(MAX_DECOMPRESSED_BYTES),
                        )
                    }
                        .extensionList!!
                        .toAvailableExtensions(store)
                }
            } else {
                val storeBaseUrl = store.indexUrl.removeSuffix("/repo.json")
                // KMK -->
                network.client.newCall(GET("$storeBaseUrl/index.min.json")).awaitSuccess().use { response ->
                    val source = response.bodySource()
                    // KMK <--
                    json.decodeFromBufferedSource<List<NetworkLegacyExtension>>(source)
                        .map { it.toAvailableExtension(store, storeBaseUrl) }
                }
            }
            Result.success(extensions)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * The response body, decompressed when gzipped, capped on both sides (#114).
     *
     * The declared `Content-Length` is checked first so an oversized body is refused before it is
     * downloaded; the streamed cap is what actually enforces the limit, because a missing length
     * reads as -1 and a server is free to lie. The cap is applied to the *decompressed* stream so
     * a small gzipped index cannot expand past it while a decoder reads it to the end.
     */
    private fun Response.bodySource(): BufferedSource {
        val declared = body.contentLength()
        if (declared > MAX_COMPRESSED_BYTES) {
            throw IOException("Extension index too large: declared ${declared}B exceeds $MAX_COMPRESSED_BYTES")
        }
        return body.source()
            .withByteLimit(MAX_COMPRESSED_BYTES)
            .decompressIfGzipped()
            .withByteLimit(MAX_DECOMPRESSED_BYTES)
    }

    private fun BufferedSource.decompressIfGzipped(): BufferedSource {
        val isGzip = peek().use { peeked ->
            try {
                // readShort() is signed; mask before comparing so the magic is a byte pair rather
                // than a value that happens to stay positive.
                (peeked.readShort().toInt() and 0xFFFF) == 0x1f8b
            } catch (_: Exception) {
                false
            }
        }

        return if (isGzip) gzip().buffer() else this
    }
}
