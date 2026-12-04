import ca.mpreg.webgpuviewer.viewer.continuousScrollAfterPageHeightChange
import ca.mpreg.webgpuviewer.viewer.shouldHoldDocumentEndAfterPageHeightChange
import java.io.File

private var failures = 0

private fun check(label: String, condition: Boolean) {
    if (condition) {
        println("ok: $label")
    } else {
        failures++
        println("FAIL: $label")
    }
}

private fun close(actual: Double, expected: Double): Boolean = kotlin.math.abs(actual - expected) < 0.0001

fun main() {
    check(
        "decode growth preserves the absolute reading offset",
        close(
            continuousScrollAfterPageHeightChange(1_600.0, 1_920f, 8_192f, viewportResized = false),
            1_600.0,
        ),
    )
    check(
        "decode growth near the placeholder bottom cannot teleport to the decoded page bottom",
        close(
            continuousScrollAfterPageHeightChange(1_900.0, 1_920f, 8_192f, viewportResized = false),
            1_900.0,
        ),
    )
    check(
        "decode shrink stops at the new page bottom instead of rescaling the reader through it",
        close(
            continuousScrollAfterPageHeightChange(1_600.0, 1_920f, 1_000f, viewportResized = false),
            1_000.0,
        ),
    )
    check(
        "a real viewport resize retains fractional progress",
        close(
            continuousScrollAfterPageHeightChange(1_600.0, 1_920f, 3_840f, viewportResized = true),
            3_200.0,
        ),
    )
    check(
        "a real viewport shrink retains fractional progress",
        close(
            continuousScrollAfterPageHeightChange(1_600.0, 3_840f, 1_920f, viewportResized = true),
            800.0,
        ),
    )
    check(
        "an unchanged height leaves the offset alone",
        continuousScrollAfterPageHeightChange(1_600.0, 1_920f, 1_920f, false) == 1_600.0,
    )
    check(
        "an unmeasured old height leaves the offset alone",
        continuousScrollAfterPageHeightChange(1_600.0, 0f, 8_192f, false) == 1_600.0,
    )
    check(
        "an unmeasured new height leaves the offset alone",
        continuousScrollAfterPageHeightChange(1_600.0, 1_920f, 0f, false) == 1_600.0,
    )
    check(
        "an invalid height leaves the offset alone",
        continuousScrollAfterPageHeightChange(1_600.0, Float.NaN, 8_192f, false) == 1_600.0,
    )
    check(
        "a placeholder being at its old bottom does not pin the reader to the decoded bottom",
        !shouldHoldDocumentEndAfterPageHeightChange(viewportResized = false, wasAtDocumentEnd = true),
    )
    check(
        "a viewport resize retains a real document-end pin",
        shouldHoldDocumentEndAfterPageHeightChange(viewportResized = true, wasAtDocumentEnd = true),
    )
    check(
        "viewport resizing never manufactures an end pin",
        !shouldHoldDocumentEndAfterPageHeightChange(viewportResized = true, wasAtDocumentEnd = false),
    )

    val state = File(
        "external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/viewer/ImageViewerContinuousState.kt",
    ).readText()
    check(
        "the real capture path uses the decode-aware end-pin policy",
        "val wasPinned = shouldHoldDocumentEndAfterPageHeightChange(" in state,
    )

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
