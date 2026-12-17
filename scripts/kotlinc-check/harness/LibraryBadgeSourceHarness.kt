// Harness for the library badge source policy (issue #174).
// Run with scripts/kotlinc-check/run-harness.sh LibraryBadgeSource.
import eu.kanade.tachiyomi.ui.library.canResolveLibraryBadgeSource

private var failures = 0

private fun check(name: String, actual: Boolean, expected: Boolean) {
    val ok = actual == expected
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
    if (!ok) failures++
}

fun main() {
    // Before the extension scan finishes every lookup is a stub, and a stub badge reads as
    // "not installed" - so nothing may be resolved, whichever badges are enabled.
    check(
        "no source before the scan, both badges",
        canResolveLibraryBadgeSource(sourcesInitialized = false, sourceBadge = true, languageBadge = true),
        false,
    )
    check(
        "no source before the scan, source badge only",
        canResolveLibraryBadgeSource(sourcesInitialized = false, sourceBadge = true, languageBadge = false),
        false,
    )

    // Once the scan is done the badges get real sources.
    check(
        "source after the scan, source badge",
        canResolveLibraryBadgeSource(sourcesInitialized = true, sourceBadge = true, languageBadge = false),
        true,
    )
    check(
        "source after the scan, language badge",
        canResolveLibraryBadgeSource(sourcesInitialized = true, sourceBadge = false, languageBadge = true),
        true,
    )

    // No badge consumes a source, so none is looked up even after the scan.
    check(
        "no lookup when no badge is shown",
        canResolveLibraryBadgeSource(sourcesInitialized = true, sourceBadge = false, languageBadge = false),
        false,
    )

    if (failures > 0) {
        println("$failures check(s) failed")
        kotlin.system.exitProcess(1)
    }
    println("all checks passed")
}
