package eu.kanade.tachiyomi.data.track.kitsu

import io.kotest.matchers.shouldBe
import io.mockk.mockk
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class KitsuApiRateLimitTest {

    @Test
    fun `auth client uses explicit Kitsu rate limit`() {
        val api = KitsuApi(
            client = OkHttpClient(),
            interceptor = mockk<KitsuInterceptor>(relaxed = true),
        )

        val authClient = KitsuApi::class.java.getDeclaredField("authClient").apply {
            isAccessible = true
        }.get(api) as OkHttpClient

        val rateLimiter = authClient.interceptors.single {
            it.javaClass.name == "eu.kanade.tachiyomi.network.interceptor.RateLimitInterceptor"
        }

        rateLimiter.javaClass.getDeclaredField("permits").apply {
            isAccessible = true
        }.getInt(rateLimiter) shouldBe 8
        rateLimiter.javaClass.getDeclaredField("rateLimitMillis").apply {
            isAccessible = true
        }.getLong(rateLimiter) shouldBe 15_000L
    }
}
