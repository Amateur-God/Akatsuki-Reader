package eu.kanade.tachiyomi.network.interceptor

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import okhttp3.Request
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

// AK: which User-Agent each host's requests go out with after a Cloudflare solve
@Execution(ExecutionMode.CONCURRENT)
class ClearedUserAgentsTest {

    private fun request(host: String, userAgent: String) =
        Request.Builder().url("https://$host/chapter/1").header("User-Agent", userAgent).build()

    @Test
    fun `requests to a host go out with the user agent its clearance was earned with`() {
        val agents = ClearedUserAgents()
        val own = request("a.example", SOURCE)

        agents.solved(own = own, solvedWith = request("a.example", DESKTOP))

        agents.apply(own).header("User-Agent") shouldBe DESKTOP
        // Other sites keep their own
        val other = request("b.example", SOURCE)
        agents.apply(other) shouldBeSameInstanceAs other
    }

    @Test
    fun `a solve with the request's own user agent drops an earlier pin`() {
        val agents = ClearedUserAgents()
        val own = request("a.example", SOURCE)
        // FlareSolverr solved it with its desktop agent
        agents.solved(own = own, solvedWith = request("a.example", DESKTOP))

        // FlareSolverr is turned off; the next challenge clears the old clearance and solves with the source's agent
        agents.forget("a.example")
        agents.apply(own).header("User-Agent") shouldBe SOURCE
        agents.solved(own = own, solvedWith = own)

        agents.apply(own).header("User-Agent") shouldBe SOURCE
    }

    @Test
    fun `the pin is applied to the caller's own request, so a dropped pin is honoured`() {
        val agents = ClearedUserAgents()
        val own = request("a.example", SOURCE)
        agents.solved(own = own, solvedWith = request("a.example", STOCK))
        val sentBefore = agents.apply(own)
        sentBefore.header("User-Agent") shouldBe STOCK

        agents.forget("a.example")

        // A waiter rebuilds from its own request, not from what was sent before
        agents.apply(own).header("User-Agent") shouldBe SOURCE
    }

    private companion object {
        const val SOURCE = "Source's own UA"
        const val DESKTOP = "Mozilla/5.0 (X11; Linux x86_64) Chrome/140.0.0.0"
        const val STOCK = "Mozilla/5.0 (Linux; Android 10; K) Chrome/149.0.0.0 Mobile"
    }
}
