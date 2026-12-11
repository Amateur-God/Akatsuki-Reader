package eu.kanade.tachiyomi.akatsuki

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** Akatsuki: GraphQL shapes of the Suwayomi API the app uses. Long ids arrive as strings. */

@Serializable
data class RemoteSourceDto(
    val id: String,
    val name: String,
    val lang: String,
    val iconUrl: String? = null,
    val supportsLatest: Boolean = false,
    val isConfigurable: Boolean = false,
    val isNsfw: Boolean = false,
    val displayName: String? = null,
    /** Raw filter list, cached so getFilterList() can answer synchronously. */
    val filters: List<JsonElement>? = null,
    /** Raw preference list, cached so the settings screen can be built synchronously. */
    val preferences: List<JsonElement>? = null,
)

@Serializable
data class RemoteMangaDto(
    val id: Int,
    val sourceId: String? = null,
    val url: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val artist: String? = null,
    val author: String? = null,
    val description: String? = null,
    val genre: List<String> = emptyList(),
    val status: String? = null,
    val initialized: Boolean = false,
    val realUrl: String? = null,
)

@Serializable
data class RemoteChapterDto(
    val id: Int,
    val url: String,
    val name: String,
    val uploadDate: String? = null,
    val chapterNumber: Float = -1f,
    val scanlator: String? = null,
    val mangaId: Int,
    val sourceOrder: Int = 0,
    val realUrl: String? = null,
)

@Serializable
data class PendingChallengeDto(
    val host: String,
    val url: String,
    val since: String? = null,
    val failures: Int = 0,
)

@Serializable
data class MangaPageDto(
    val mangas: List<RemoteMangaDto>,
    val hasNextPage: Boolean,
)

@Serializable
data class TypedJson(
    @SerialName("__typename") val type: String,
)
