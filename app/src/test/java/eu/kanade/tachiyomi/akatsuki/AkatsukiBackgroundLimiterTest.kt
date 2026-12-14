package eu.kanade.tachiyomi.akatsuki

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

class AkatsukiBackgroundLimiterTest {

    private suspend fun peak(limiter: AkatsukiBackgroundLimiter, requests: Int, onStart: (Int) -> Unit = {}): Int {
        val running = AtomicInteger()
        val most = AtomicInteger()
        withContext(Dispatchers.Default) {
            (1..requests).map { i ->
                async {
                    limiter.withSlot {
                        val now = running.incrementAndGet()
                        most.updateAndGet { maxOf(it, now) }
                        onStart(i)
                        delay(30)
                        running.decrementAndGet()
                    }
                }
            }.awaitAll()
        }
        return most.get()
    }

    @Test
    fun `without a word from the server there is no limit`() = runBlocking<Unit> {
        withTimeout(10_000) { peak(AkatsukiBackgroundLimiter(), 30) } shouldBe 30
    }

    @Test
    fun `the server's limit applies as it says`() = runBlocking<Unit> {
        val limiter = AkatsukiBackgroundLimiter()
        limiter.update(3)
        withTimeout(10_000) { peak(limiter, 20) } shouldBe 3
        limiter.update(250)
        limiter.currentLimit shouldBe 250
        limiter.update(0)
        limiter.currentLimit shouldBe 1
        limiter.update(null)
        limiter.currentLimit shouldBe 1
    }

    @Test
    fun `a raised limit lets waiting requests through`() = runBlocking<Unit> {
        val limiter = AkatsukiBackgroundLimiter().apply { update(1) }
        // the server raises its limit while requests are waiting: in the answer to whichever one went first
        val started = AtomicInteger()
        val most = withTimeout(10_000) { peak(limiter, 12) { if (started.getAndIncrement() == 0) limiter.update(4) } }
        most shouldBe 4
        limiter.running shouldBe 0
    }

    @Test
    fun `a failed request gives its slot back`() = runBlocking<Unit> {
        val limiter = AkatsukiBackgroundLimiter().apply { update(1) }
        runCatching { limiter.withSlot { error("boom") } }
        limiter.running shouldBe 0
        withTimeout(2_000) { limiter.withSlot { "ok" } } shouldBe "ok"
    }

    @Test
    fun `busy waits follow Retry-After, grow, and are spread out`() {
        val random = Random(1)
        val first = AkatsukiBackgroundLimiter.backoff(retryAfter = 2, attempt = 0, random = random)
        (first >= 2.seconds && first < 3.seconds) shouldBe true
        val third = AkatsukiBackgroundLimiter.backoff(retryAfter = 2, attempt = 2, random = random)
        (third >= 6.seconds && third < 7.seconds) shouldBe true
        // a missing or silly Retry-After is bounded
        (AkatsukiBackgroundLimiter.backoff(null, 0, random) >= 2.seconds) shouldBe true
        (AkatsukiBackgroundLimiter.backoff(100_000, 0, random) < 61.seconds) shouldBe true
        // however long the server stays busy, it is asked again at least once a minute
        (AkatsukiBackgroundLimiter.backoff(30, 50, random) < 61.seconds) shouldBe true
    }

    @Test
    fun `background work is marked, and the mark carries into child coroutines`() = runBlocking<Unit> {
        AkatsukiBackground.isActive() shouldBe false
        withContext(Dispatchers.Default + AkatsukiBackground) {
            AkatsukiBackground.isActive() shouldBe true
            async { AkatsukiBackground.isActive() }.await() shouldBe true
        }
        AkatsukiBackground.isActive() shouldBe false
    }
}
