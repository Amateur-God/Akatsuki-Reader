import ca.mpreg.webgpuviewer.viewer.ContinuousPageBand
import ca.mpreg.webgpuviewer.viewer.continuousFastPageBand
import ca.mpreg.webgpuviewer.viewer.continuousTilePageBand
import kotlin.math.abs

private var failures = 0

private fun check(label: String, condition: Boolean, detail: String = "") {
    if (condition) {
        println("ok: $label")
    } else {
        failures++
        println("FAIL: $label${if (detail.isEmpty()) "" else " — $detail"}")
    }
}

private fun tileBand(
    anchorY: Float,
    scale: Float,
    docTop: Float,
    contentHeight: Float,
    shiftY: Float = 0f,
): ContinuousPageBand = continuousTilePageBand(
    anchorY = anchorY,
    scale = scale,
    docTop = docTop,
    contentHeight = contentHeight,
    shiftY = shiftY,
)

private fun band(
    tiled: Boolean,
    anchorY: Float,
    scale: Float,
    docTop: Float,
    contentHeight: Float,
    shiftY: Float = 0f,
): ContinuousPageBand = if (tiled) {
    tileBand(anchorY, scale, docTop, contentHeight, shiftY)
} else {
    continuousFastPageBand(anchorY, scale, docTop, contentHeight, shiftY)
}

private fun checkSeam(
    label: String,
    upperTiled: Boolean,
    lowerTiled: Boolean,
    anchorY: Float,
    scale: Float = 1f,
    upperHeight: Float = 1_000f,
    lowerHeight: Float = 1_200f,
    gap: Float = 0f,
    shiftY: Float = 0f,
) {
    val upper = band(upperTiled, anchorY, scale, 0f, upperHeight, shiftY)
    val lower = band(lowerTiled, anchorY, scale, upperHeight + gap, lowerHeight, shiftY)
    val actualGap = lower.top - upper.bottom
    check(label, abs(actualGap - gap) < 0.001f, "expected ${gap}px, got ${actualGap}px")
}

fun main() {
    checkSeam("all-fast ordinary pages meet exactly", false, false, 100.4f)
    checkSeam("all-tile ordinary pages meet exactly", true, true, 100.4f)
    checkSeam("cached upper page meets fast lower page", true, false, 100.4f)
    checkSeam("fast upper page meets cached lower page", false, true, 100.4f)
    checkSeam("mixed paths stay seamless while zoomed", true, false, 100.4f, scale = 1.25f)
    checkSeam("mixed paths preserve an intentional page gap", true, false, 100.4f, gap = 24f)
    checkSeam("mixed paths preserve crop-shifted geometry", false, true, 100.4f, shiftY = 12.5f)

    var fractionalFailures = 0
    var worstGap = 0f
    for (i in 0 until 1_000) {
        val anchorY = 100.01f + i * 0.013f
        val upper = tileBand(anchorY, 0.75f, 0f, 1_333.3335f)
        val lower = continuousFastPageBand(anchorY, 0.75f, 1_333.3335f, 1_777.7778f)
        val gap = abs(lower.top - upper.bottom)
        if (gap >= 0.001f) fractionalFailures++
        worstGap = maxOf(worstGap, gap)
    }
    check(
        "mixed paths are seamless across 1,000 fractional camera positions",
        fractionalFailures == 0,
        "$fractionalFailures mismatches, worst $worstGap px",
    )

    var docTop = 0f
    repeat(500) { docTop += 1_333.3335f }
    val longUpper = tileBand(250.4f, 1f, docTop, 1_333.3335f)
    val longLower = continuousFastPageBand(250.4f, 1f, docTop + 1_333.3335f, 1_200f)
    check(
        "long-document mixed-path seam does not drift",
        abs(longLower.top - longUpper.bottom) < 0.001f,
        "gap ${longLower.top - longUpper.bottom}px at docTop $docTop",
    )

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
