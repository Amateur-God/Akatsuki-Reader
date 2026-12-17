package eu.kanade.tachiyomi.data.track.anilist

import eu.kanade.tachiyomi.data.track.anilist.dto.ALOAuth
import kotlinx.serialization.Serializable

// INKUMI -->
@Serializable
data class AniListAccount(
    val userId: Int,
    val username: String,
    val avatarUrl: String? = null,
    val scoreType: String = Anilist.POINT_10,
    val oauth: ALOAuth,
    val isDefault: Boolean = false,
    val isExpired: Boolean = false,
) {
    val id: String
        get() = userId.toString()

    val displayName: String
        get() = username.takeIf { it.isNotBlank() } ?: id
}
// INKUMI <--
