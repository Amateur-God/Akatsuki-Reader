// Harness for the clearance a challenged request reuses instead of solving again (issues #121, #181).
// Run with scripts/kotlinc-check/run-harness.sh CloudflareClearance.
import eu.kanade.tachiyomi.network.interceptor.CloudflareClearance

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
    if (!ok) failures++
}

fun main() {
    // The request's own Cookie header is the only record of the clearance the server rejected.
    check("no header", CloudflareClearance.sentClearance(null), null)
    check("blank header", CloudflareClearance.sentClearance("   "), null)
    check("only cookie", CloudflareClearance.sentClearance("cf_clearance=abc"), "abc")
    check(
        "among other cookies",
        CloudflareClearance.sentClearance("session=1; cf_clearance=abc; theme=dark"),
        "abc",
    )
    check("no space after separator", CloudflareClearance.sentClearance("a=1;cf_clearance=abc"), "abc")
    check("not present", CloudflareClearance.sentClearance("session=1; theme=dark"), null)
    check("name lookalike", CloudflareClearance.sentClearance("not_cf_clearance=abc"), null)
    check("suffix lookalike", CloudflareClearance.sentClearance("cf_clearance_old=abc"), null)
    check("deleted value", CloudflareClearance.sentClearance("cf_clearance="), null)
    check("no value separator", CloudflareClearance.sentClearance("cf_clearance"), null)
    check("value keeps its equals", CloudflareClearance.sentClearance("cf_clearance=abc=def"), "abc=def")
    check("other cookie name", CloudflareClearance.sentClearance("cf_clearance=abc", "other"), null)

    // A clearance this request did not send is newer: reuse it, do not delete it and re-solve.
    check("newer clearance is reused", CloudflareClearance.shouldReuseStored("new", "old"), true)
    check("clearance appears in flight", CloudflareClearance.shouldReuseStored("new", null), true)
    check("the sent clearance is stale", CloudflareClearance.shouldReuseStored("old", "old"), false)
    check("nothing stored", CloudflareClearance.shouldReuseStored(null, "old"), false)
    check("empty stored value", CloudflareClearance.shouldReuseStored("", "old"), false)
    check("neither side has one", CloudflareClearance.shouldReuseStored(null, null), false)

    println(if (failures == 0) "\nALL PASS" else "\n$failures FAILURES")
    if (failures > 0) kotlin.system.exitProcess(1)
}
