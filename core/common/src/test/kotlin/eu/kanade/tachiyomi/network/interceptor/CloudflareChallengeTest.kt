package eu.kanade.tachiyomi.network.interceptor

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class CloudflareChallengeTest {

    @Test
    fun `popup preference gates registration and previous clearance is preserved`() {
        val previousForeground = CloudflareChallenge.isAppInForeground
        val previousShow = CloudflareChallenge.show
        var shown: CloudflareChallenge.Pending? = null

        try {
            CloudflareChallenge.finish(false)
            CloudflareChallenge.isAppInForeground = { true }
            CloudflareChallenge.show = { shown = it }

            CloudflareChallenge.request(
                url = "https://example.com/chapter/1",
                headers = emptyMap(),
                popupEnabled = false,
                previousClearance = "stale",
            ) shouldBe null
            shown shouldBe null

            val result: CompletableDeferred<Boolean>? = CloudflareChallenge.request(
                url = "https://example.com/chapter/1",
                headers = emptyMap(),
                popupEnabled = true,
                previousClearance = "stale",
            )

            result shouldBe shown?.result
            shown?.host shouldBe "example.com"
            shown?.previousClearance shouldBe "stale"
        } finally {
            CloudflareChallenge.finish(false)
            CloudflareChallenge.isAppInForeground = previousForeground
            CloudflareChallenge.show = previousShow
        }
    }
}
