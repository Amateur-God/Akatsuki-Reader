import eu.kanade.tachiyomi.ui.reader.viewer.AutoWebtoonPolicy

private var failures = 0

private fun check(label: String, actual: Boolean, expected: Boolean) {
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "ok:" else "FAIL:"} $label (expected=$expected actual=$actual)")
}

fun main() {
    // An ordinary page (1200x1700) is not a strip, however tall it looks next to a phone.
    check("an ordinary page is not a strip", AutoWebtoonPolicy.isLongStrip(1200, 1700), false)
    // A double-page scan is wider than tall.
    check("a double page is not a strip", AutoWebtoonPolicy.isLongStrip(1700, 1200), false)
    // The shortest strip worth switching the reader for.
    check(
        "a page at the threshold is a strip",
        AutoWebtoonPolicy.isLongStrip(1000, 2500),
        true,
    )
    // The shape issue #168 is about: a long strip that no tag mentions.
    check(
        "a tall strip is a strip",
        AutoWebtoonPolicy.isLongStrip(800, 4000),
        true,
    )
    check(
        "a very tall strip is a strip",
        AutoWebtoonPolicy.isLongStrip(800, 12000),
        true,
    )
    // Just under the threshold stays paged: the reader must not move on a near miss.
    check(
        "a page just under the threshold is not a strip",
        AutoWebtoonPolicy.isLongStrip(1000, 2499),
        false,
    )
    // A page whose size could not be read is never a strip.
    check("an unmeasured page is not a strip", AutoWebtoonPolicy.isLongStrip(0, 0), false)
    check("a page with no width is not a strip", AutoWebtoonPolicy.isLongStrip(0, 4000), false)
    check("a page with no height is not a strip", AutoWebtoonPolicy.isLongStrip(800, 0), false)
    check("a negative size is not a strip", AutoWebtoonPolicy.isLongStrip(-800, 4000), false)

    // ---- which reading mode the reader opens in ----
    // The flag values are persisted preferences, so they are fixed: 1 = left to right,
    // 2 = right to left, 4 = webtoon, 5 = continuous vertical.
    val ltr = 1
    val rtl = 2
    val webtoon = 4
    val continuousVertical = 5
    val continuousModes = setOf(webtoon, continuousVertical)
    val fallback = rtl

    // A measured strip with no tags at all is the shape of issue #168.
    check(
        "a measured strip opens in the webtoon viewer",
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = true,
            taggedMode = null,
            webtoonMode = webtoon,
            continuousModes = continuousModes,
            mtlEnabled = false,
            fallback = fallback,
        ) == webtoon,
        true,
    )
    // The page outranks the tags: a tag that asks for a paged viewer loses to a measured strip.
    check(
        "a measured strip outranks a tag that asks for a pager",
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = true,
            taggedMode = rtl,
            webtoonMode = webtoon,
            continuousModes = continuousModes,
            mtlEnabled = false,
            fallback = fallback,
        ) == webtoon,
        true,
    )
    // A tag still works on its own when no page was measured.
    check(
        "a tagged strip opens in the webtoon viewer",
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = false,
            taggedMode = webtoon,
            webtoonMode = webtoon,
            continuousModes = continuousModes,
            mtlEnabled = false,
            fallback = fallback,
        ) == webtoon,
        true,
    )
    check(
        "a tag that asks for a pager is honoured",
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = false,
            taggedMode = rtl,
            webtoonMode = webtoon,
            continuousModes = continuousModes,
            mtlEnabled = false,
            fallback = fallback,
        ) == rtl,
        true,
    )
    // MTL is paged-only: a continuous candidate is declined while the overlay is on.
    check(
        "a measured strip yields to the translation overlay",
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = true,
            taggedMode = null,
            webtoonMode = webtoon,
            continuousModes = continuousModes,
            mtlEnabled = true,
            fallback = fallback,
        ) == fallback,
        true,
    )
    check(
        "a tagged strip yields to the translation overlay",
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = false,
            taggedMode = webtoon,
            webtoonMode = webtoon,
            continuousModes = continuousModes,
            mtlEnabled = true,
            fallback = fallback,
        ) == fallback,
        true,
    )
    // A paged candidate is not declined by the overlay: only the continuous ones are.
    check(
        "a paged tag survives the translation overlay",
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = false,
            taggedMode = ltr,
            webtoonMode = webtoon,
            continuousModes = continuousModes,
            mtlEnabled = true,
            fallback = fallback,
        ) == ltr,
        true,
    )
    // Nothing to go on: the fallback decides.
    check(
        "an unmeasured, untagged manga falls back",
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = false,
            taggedMode = null,
            webtoonMode = webtoon,
            continuousModes = continuousModes,
            mtlEnabled = false,
            fallback = fallback,
        ) == fallback,
        true,
    )
    check(
        "continuous vertical is a continuous mode",
        AutoWebtoonPolicy.resolveMode(
            measuredStrip = false,
            taggedMode = continuousVertical,
            webtoonMode = webtoon,
            continuousModes = continuousModes,
            mtlEnabled = true,
            fallback = fallback,
        ) == fallback,
        true,
    )

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}
