package eu.kanade.tachiyomi.data.track.anilist

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.track.anilist.dto.ALOAuth
import eu.kanade.tachiyomi.data.track.anilist.dto.isExpired
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

class AnilistInterceptor(
    val anilist: Anilist,
    private val accountId: String = "",
    private var token: String? = null,
) : Interceptor {

    /**
     * OAuth object used for authenticated requests.
     *
     * Anilist returns the date without milliseconds. We fix that and make the token expire 1 minute
     * before its original expiration date.
     */
    private var oauth: ALOAuth? = null
        set(value) {
            field = value?.copy(expires = value.expires * 1000 - 60 * 1000)
        }

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()

        if (oauth == null) {
            oauth = anilist.loadOAuth(accountId)
        }
        val activeToken = token?.takeIf { it.isNotEmpty() } ?: oauth?.accessToken
        if (activeToken.isNullOrEmpty()) {
            throw Exception("Not authenticated with Anilist")
        }
        // Refresh access token if null or expired.
        val currentOauth = oauth
        if (currentOauth == null) {
            throw IOException("No authentication token")
        }
        if (currentOauth.isExpired()) {
            val label = anilist.accountFor(accountId)?.displayName ?: accountId.ifBlank { "AniList" }
            if (accountId.isNotBlank()) {
                anilist.markAccountExpired(accountId)
            } else {
                anilist.logout()
            }
            throw IOException("AniList ($label) session expired — please re-login")
        }

        // Add the authorization header to the original request.
        val authRequest = originalRequest.newBuilder()
            .addHeader("Authorization", "Bearer ${currentOauth.accessToken}")
            .header("User-Agent", "Hyoukan v${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
            .build()

        val response = chain.proceed(authRequest)
        if (response.code == 401) {
            val label = anilist.accountFor(accountId)?.displayName ?: accountId.ifBlank { "AniList" }
            response.close()
            if (accountId.isNotBlank()) {
                anilist.markAccountExpired(accountId)
            } else {
                anilist.logout()
            }
            throw IOException("AniList ($label) session expired — please re-login")
        }
        return response
    }

    /**
     * Called when the user authenticates with Anilist for the first time. Sets the refresh token
     * and the oauth object.
     */
    fun setAuth(oauth: ALOAuth?, persist: Boolean = true) {
        token = oauth?.accessToken
        this.oauth = oauth
        if (persist) {
            anilist.saveOAuth(oauth, accountId)
        }
    }
}
