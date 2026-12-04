package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/** Build-scoped diagnostic strike transitions; none of these results gates renderer selection. */
@Execution(ExecutionMode.CONCURRENT)
class WebGpuHealthPolicyTest {

    private val build = "1.25.3-12000"
    private val otherBuild = "1.25.3-11981"

    private fun record(strikes: Int, build: String? = this.build) =
        WebGpuHealthPolicy.Record(strikes = strikes, build = build)

    @Test
    fun `a fresh install has no strikes`() {
        WebGpuHealthPolicy.strikesForBuild(WebGpuHealthPolicy.EMPTY, build) shouldBe 0
    }

    @Test
    fun `strikes accumulate for diagnostics`() {
        val once = WebGpuHealthPolicy.afterStrike(WebGpuHealthPolicy.EMPTY, build)
        val twice = WebGpuHealthPolicy.afterStrike(once, build)
        WebGpuHealthPolicy.strikesForBuild(once, build) shouldBe 1
        WebGpuHealthPolicy.strikesForBuild(twice, build) shouldBe 2
    }

    @Test
    fun `the diagnostic count is capped`() {
        var record = WebGpuHealthPolicy.EMPTY
        repeat(50) { record = WebGpuHealthPolicy.afterStrike(record, build) }
        WebGpuHealthPolicy.strikesForBuild(record, build) shouldBe 2
        record.strikes shouldBe 2
    }

    @Test
    fun `a count recorded by another build is not this build's`() {
        val foreign = record(strikes = 2, build = otherBuild)
        WebGpuHealthPolicy.shouldDiscard(foreign, build).shouldBeTrue()
        WebGpuHealthPolicy.strikesForBuild(foreign, build) shouldBe 0
    }

    @Test
    fun `a strike after a foreign record starts at one for this build`() {
        val next = WebGpuHealthPolicy.afterStrike(record(strikes = 2, build = otherBuild), build)
        next.strikes shouldBe 1
        next.build shouldBe build
    }

    @Test
    fun `an untagged count is discarded`() {
        val untagged = record(strikes = 2, build = null)
        WebGpuHealthPolicy.shouldDiscard(untagged, build).shouldBeTrue()
        WebGpuHealthPolicy.strikesForBuild(untagged, build) shouldBe 0
    }

    @Test
    fun `an empty record is not worth erasing`() {
        WebGpuHealthPolicy.shouldDiscard(WebGpuHealthPolicy.EMPTY, build).shouldBeFalse()
    }

    @Test
    fun `the same build is never discarded`() {
        WebGpuHealthPolicy.shouldDiscard(record(strikes = 1), build).shouldBeFalse()
        WebGpuHealthPolicy.strikesForBuild(record(strikes = 1), build) shouldBe 1
    }

    @Test
    fun `an unclean-session marker only counts for the build that wrote it`() {
        WebGpuHealthPolicy.uncleanSessionCounts(build, build).shouldBeTrue()
        WebGpuHealthPolicy.uncleanSessionCounts(otherBuild, build).shouldBeFalse()
        WebGpuHealthPolicy.uncleanSessionCounts(null, build).shouldBeFalse()
    }

    @Test
    fun `a record from a newer build is discarded too`() {
        WebGpuHealthPolicy.shouldDiscard(record(strikes = 2, build = "1.25.4-13001"), build)
            .shouldBeTrue()
    }

    @Test
    fun `a clean session clears the count`() {
        val cleared = WebGpuHealthPolicy.afterHealthySession(record(strikes = 2))
        WebGpuHealthPolicy.strikesForBuild(cleared, build) shouldBe 0
        cleared.build shouldBe null
    }

    @Test
    fun `a clean session on an empty record does not allocate a new one`() {
        val empty = WebGpuHealthPolicy.EMPTY
        (WebGpuHealthPolicy.afterHealthySession(empty) === empty).shouldBeTrue()
    }

    @Test
    fun `a clean session after foreign strikes returns the empty record`() {
        WebGpuHealthPolicy.afterHealthySession(record(strikes = 2, build = otherBuild)) shouldBe
            WebGpuHealthPolicy.EMPTY
    }

    @Test
    fun `a reset returns the empty record`() {
        WebGpuHealthPolicy.afterReset() shouldBe WebGpuHealthPolicy.EMPTY
    }

    @Test
    fun `the session loss threshold alias remains aligned`() {
        WebGpuHealth.SESSION_LOSS_STRIKE_THRESHOLD shouldBe
            WebGpuHealthPolicy.SESSION_LOSS_STRIKE_THRESHOLD
    }

    @Test
    fun `a negative stored count reads as zero`() {
        WebGpuHealthPolicy.strikesForBuild(record(strikes = -3), build) shouldBe 0
    }
}
