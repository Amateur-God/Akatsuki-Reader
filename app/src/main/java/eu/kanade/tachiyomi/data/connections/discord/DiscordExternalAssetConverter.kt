// AM (DISCORD) -->

package eu.kanade.tachiyomi.data.connections.discord

import eu.kanade.tachiyomi.network.await
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import timber.log.Timber

/** The media-proxy references Discord accepts for a presence's two artwork slots. */
internal data class DiscordRpcImages(
    val largeImage: String?,
    val smallImage: String?,
)

/**
 * Converts external artwork URLs into Discord media-proxy paths using the current user's token.
 *
 * Successful conversions are cached for this process. Failures deliberately are not: a later
 * presence update may retry after a transient network error, rate limit, or expired token.
 */
internal class DiscordExternalAssetConverter(
    applicationId: String,
    private val tokenProvider: () -> String,
    private val client: OkHttpClient,
    cacheMaxEntries: Int = CACHE_MAX_ENTRIES,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    private val endpoint = "https://discord.com/api/v9/applications/$applicationId/external-assets"

    private val uriCache = object : LinkedHashMap<String, String>(cacheMaxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
            size > cacheMaxEntries
    }
    private val uriCacheLock = Any()

    init {
        require(cacheMaxEntries > 0) { "cacheMaxEntries must be positive" }
    }

    /** Converts both presence artwork slots, omitting either one whose conversion fails. */
    suspend fun convert(largeImageUrl: String?, smallImageUrl: String?): DiscordRpcImages =
        DiscordRpcImages(
            largeImage = toMediaProxyUrl(largeImageUrl),
            smallImage = toMediaProxyUrl(smallImageUrl),
        )

    /** Returns an `mp:` asset path, or null when [imageUrl] cannot be converted safely. */
    suspend fun toMediaProxyUrl(imageUrl: String?): String? {
        if (imageUrl.isNullOrBlank()) return null
        if (imageUrl.startsWith(MP_PREFIX)) return imageUrl

        val httpUrl = imageUrl.toHttpUrlOrNull() ?: return null
        if (httpUrl.scheme != "http" && httpUrl.scheme != "https") return null

        cached(imageUrl)?.let { return it }
        val token = tokenProvider()
        if (token.isBlank()) return null

        val payload = json.encodeToString(ExternalAssetRequest(urls = listOf(imageUrl)))
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", token)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return try {
            val response: Response = client.newCall(request).await()
            response.use {
                if (!it.isSuccessful) {
                    // Never log the body: Discord errors can echo request data, and cover URLs
                    // may be private. The status code is enough to diagnose the failure class.
                    Timber.tag(TAG).w("Discord artwork conversion failed with HTTP ${response.code}")
                    return@use null
                }

                val mediaProxyPath = json.decodeFromString<List<ExternalAsset>>(response.body.string())
                    .firstOrNull()
                    ?.externalAssetPath
                    ?.takeUnless {
                        it.isBlank() || !it.startsWith(EXTERNAL_ASSET_PREFIX) || it.contains(UNFETCHABLE_ASSET)
                    }
                    ?.let { "$MP_PREFIX$it" }

                if (mediaProxyPath == null) {
                    Timber.tag(TAG).w("Discord artwork conversion returned no usable asset path")
                } else {
                    remember(imageUrl, mediaProxyPath)
                }
                mediaProxyPath
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Parser exceptions can quote the response body and network exceptions can echo URLs;
            // log only the failure class, never the throwable message, body, or token.
            Timber.tag(TAG).w("Discord artwork conversion failed (${e.javaClass.simpleName})")
            null
        }
    }

    private fun cached(imageUrl: String): String? = synchronized(uriCacheLock) { uriCache[imageUrl] }

    private fun remember(imageUrl: String, mediaProxyPath: String) = synchronized(uriCacheLock) {
        uriCache[imageUrl] = mediaProxyPath
    }

    @Serializable
    private data class ExternalAssetRequest(
        val urls: List<String>,
    )

    @Serializable
    private data class ExternalAsset(
        @SerialName("external_asset_path")
        val externalAssetPath: String? = null,
    )

    private companion object {
        const val TAG = "DiscordExternalAsset"
        const val MP_PREFIX = "mp:"
        const val EXTERNAL_ASSET_PREFIX = "external/"
        const val UNFETCHABLE_ASSET = "external/Not Found"
        const val CACHE_MAX_ENTRIES = 64
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

// <-- AM (DISCORD)
