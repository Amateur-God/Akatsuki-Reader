import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.LOADING_ICON_RESOURCE_NAME
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.LOADING_SPIN_PERIOD_MS
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.loadingProgressPercent
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.loadingSpinEase
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.predictedLoadingFootprint
import java.io.File
import kotlin.math.abs

private fun check(name: String, condition: Boolean) {
    if (!condition) throw AssertionError(name)
    println("PASS  $name")
}

fun main() {
    check("one eased revolution takes the splash period", LOADING_SPIN_PERIOD_MS == 1200)
    check("spin starts at zero", loadingSpinEase(0f) == 0f)
    check("spin ends at one", loadingSpinEase(1f) == 1f)
    check("spin midpoint is one half", loadingSpinEase(0.5f) == 0.5f)
    check("spin easing is cubic in the first half", abs(loadingSpinEase(0.25f) - 0.0625f) < 0.0001f)
    check("percentage is visible at indeterminate zero", loadingProgressPercent(0f) == 0)
    check("percentage rounds down", loadingProgressPercent(0.439f) == 43)
    check("percentage cannot overshoot", loadingProgressPercent(4f) == 100)
    check("percentage cannot go negative", loadingProgressPercent(-1f) == 0)

    val ordinary = predictedLoadingFootprint(800, 1200)!!
    check("ordinary prediction keeps dimensions", ordinary.width == 800 && ordinary.height == 1200)
    val strip = predictedLoadingFootprint(800, 20_000)!!
    check("long-strip capture is bounded", strip.width <= 2048 && strip.height <= 2048)
    check(
        "long-strip footprint preserves aspect",
        abs(strip.height.toFloat() / strip.width - 20_000f / 800f) < 0.1f,
    )
    check("invalid dimensions do not reserve a slot", predictedLoadingFootprint(0, 100) == null)

    check("loading icon is the master's replacement resource", LOADING_ICON_RESOURCE_NAME == "ic_houri")
    val vector = File("app/src/main/res/drawable/$LOADING_ICON_RESOURCE_NAME.xml").readText()
    check("master book/crystal vector is present", "M54,13 L61,25 L54,33 L47,25 Z" in vector)
    check("old pineapple path is not retained", "M51.945,44.686" !in vector)
    val loading = File("app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/HyoukanWebGpuLoading.kt").readText()
    check("Compose loading screen uses that exact resource", "R.drawable.ic_houri" in loading)
    check("Compose loading screen keeps the percentage", "loadingProgressPercent(progress)" in loading)
    check("Compose loading screen keeps the spin", "rotationZ = turn * 360f" in loading)
}
