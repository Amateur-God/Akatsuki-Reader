package eu.kanade.tachiyomi.akatsuki

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** The challenge screen must open the server's web view, which lives under /api/v1 (a bare /webview is the web UI). */
class ChallengePageUrlTest {

    @Test
    fun `opens the api web view with the site in the fragment`() {
        challengePageUrl("http://192.168.70.100:4567", "https://atsu.moe/manga/a b?x=1") shouldBe
            "http://192.168.70.100:4567/api/v1/webview#https%3A%2F%2Fatsu.moe%2Fmanga%2Fa%20b%3Fx%3D1"
    }

    @Test
    fun `keeps a server subpath and drops a trailing slash`() {
        challengePageUrl("https://example.org/suwayomi/", "https://atsu.moe") shouldBe
            "https://example.org/suwayomi/api/v1/webview#https%3A%2F%2Fatsu.moe"
    }
}
