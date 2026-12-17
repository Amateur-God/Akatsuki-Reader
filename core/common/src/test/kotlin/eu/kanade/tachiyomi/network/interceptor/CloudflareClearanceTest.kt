package eu.kanade.tachiyomi.network.interceptor

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class CloudflareClearanceTest {

    @Test
    fun `clearance must be non-empty and changed`() {
        CloudflareChallenge.isClearanceUpdated(currentValue = null, previousValue = null) shouldBe false
        CloudflareChallenge.isClearanceUpdated(currentValue = "", previousValue = null) shouldBe false
        CloudflareChallenge.isClearanceUpdated(currentValue = "new", previousValue = null) shouldBe true
        CloudflareChallenge.isClearanceUpdated(currentValue = "same", previousValue = "same") shouldBe false
        CloudflareChallenge.isClearanceUpdated(currentValue = "new", previousValue = "old") shouldBe true
        CloudflareChallenge.isClearanceUpdated(currentValue = "new", previousValue = "") shouldBe true
    }

    @Test
    fun `no cookie header means no clearance was sent`() {
        CloudflareClearance.sentClearance(null) shouldBe null
        CloudflareClearance.sentClearance("") shouldBe null
        CloudflareClearance.sentClearance("   ") shouldBe null
    }

    @Test
    fun `clearance is read among the other cookies`() {
        CloudflareClearance.sentClearance("cf_clearance=abc") shouldBe "abc"
        CloudflareClearance.sentClearance("session=1; cf_clearance=abc; theme=dark") shouldBe "abc"
        CloudflareClearance.sentClearance("session=1;cf_clearance=abc") shouldBe "abc"
        CloudflareClearance.sentClearance("session=1; theme=dark") shouldBe null
    }

    @Test
    fun `a clearance of a different name is not this site's clearance`() {
        CloudflareClearance.sentClearance("not_cf_clearance=abc") shouldBe null
        CloudflareClearance.sentClearance("cf_clearance_old=abc") shouldBe null
        CloudflareClearance.sentClearance("cf_clearance=abc", cookieName = "other") shouldBe null
    }

    @Test
    fun `an empty clearance counts as not sent`() {
        // What a previous deletion leaves behind, not something the server could have accepted.
        CloudflareClearance.sentClearance("cf_clearance=") shouldBe null
        CloudflareClearance.sentClearance("cf_clearance") shouldBe null
    }

    @Test
    fun `a value containing an equals sign survives the split`() {
        CloudflareClearance.sentClearance("cf_clearance=abc=def") shouldBe "abc=def"
    }

    @Test
    fun `a stored clearance this request did not send is reused`() {
        // Another request solved the site while this one was in flight (issue #121).
        CloudflareClearance.shouldReuseStored(storedValue = "new", sentValue = "old") shouldBe true
        CloudflareClearance.shouldReuseStored(storedValue = "new", sentValue = null) shouldBe true
    }

    @Test
    fun `the clearance the request sent is stale and must be solved again`() {
        CloudflareClearance.shouldReuseStored(storedValue = "old", sentValue = "old") shouldBe false
        CloudflareClearance.shouldReuseStored(storedValue = null, sentValue = "old") shouldBe false
        CloudflareClearance.shouldReuseStored(storedValue = "", sentValue = "old") shouldBe false
        CloudflareClearance.shouldReuseStored(storedValue = null, sentValue = null) shouldBe false
    }
}
