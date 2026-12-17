package eu.kanade.tachiyomi.data.track.anilist

import eu.kanade.tachiyomi.data.track.anilist.dto.ALOAuth
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class AniListAccountTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `decodes legacy account payload without isExpired`() {
        val payload = """
            {
              "userId": 612045,
              "username": "obito_main",
              "scoreType": "POINT_10_DECIMAL",
              "oauth": {
                "access_token": "tok",
                "token_type": "Bearer",
                "expires": 9999999999,
                "expires_in": 3600
              },
              "isDefault": true
            }
        """.trimIndent()

        val decoded = json.decodeFromString<AniListAccount>(payload)

        decoded.id shouldBe "612045"
        decoded.displayName shouldBe "obito_main"
        decoded.isDefault shouldBe true
        decoded.isExpired shouldBe false
    }

    @Test
    fun `displayName falls back to userId when username is blank`() {
        val account = AniListAccount(
            userId = 984310,
            username = "",
            oauth = ALOAuth("tok", "Bearer", 100L, 60L),
            isExpired = true,
        )

        account.id shouldBe "984310"
        account.displayName shouldBe "984310"
        account.isExpired shouldBe true
    }
}
