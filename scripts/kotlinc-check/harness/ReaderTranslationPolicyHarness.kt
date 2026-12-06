import eu.kanade.tachiyomi.ui.reader.viewer.mtlAllowedForMode
import eu.kanade.tachiyomi.ui.reader.viewer.shouldAutoResolveReaderType

private var failures = 0

private fun check(label: String, actual: Boolean, expected: Boolean) {
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "ok:" else "FAIL:"} $label (expected=$expected actual=$actual)")
}

fun main() {
    check("MTL runs in paged modes", mtlAllowedForMode(isContinuous = false), true)
    check("MTL does not run in continuous modes", mtlAllowedForMode(isContinuous = true), false)
    check(
        "MTL blocks automatic continuous reader selection",
        shouldAutoResolveReaderType(autoWebtoonEnabled = true, mtlEnabled = true, candidateIsContinuous = true),
        false,
    )
    check(
        "MTL preserves automatic paged reader selection",
        shouldAutoResolveReaderType(autoWebtoonEnabled = true, mtlEnabled = true, candidateIsContinuous = false),
        true,
    )
    check(
        "automatic continuous selection still works without MTL",
        shouldAutoResolveReaderType(autoWebtoonEnabled = true, mtlEnabled = false, candidateIsContinuous = true),
        true,
    )
    check(
        "disabled automatic selection stays disabled",
        shouldAutoResolveReaderType(autoWebtoonEnabled = false, mtlEnabled = false, candidateIsContinuous = true),
        false,
    )

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}
