import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.LOADING_ICON_RESOURCE_NAME
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.LOADING_SPIN_PERIOD_MS
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.continuousLoadingLayout
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.continuousLoadingViewportWidth
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.loadingChromeHeight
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

    val initial = continuousLoadingLayout(1080f, 1920f, 1080f, 1920f)
    check("initial Auto loader uses one viewport", initial.firstViewportHeight == 1920f)
    check("initial Auto loader needs no scale correction", initial.contentScale == 1f)

    val pageWidth = strip.width.toFloat()
    val pageHeight = strip.height.toFloat()
    val viewportWidth = 1080f
    val viewportHeight = 1920f
    val hostScale = viewportWidth / pageWidth
    val oldCentre = pageHeight * hostScale * 0.625f
    val layout = continuousLoadingLayout(pageWidth, pageHeight, viewportWidth, viewportHeight)
    val visibleCentre = layout.firstViewportHeight * hostScale * 0.625f
    check("whole-strip loader reproduces its off-screen centre", oldCentre > viewportHeight)
    check(
        "predicted loader centres inside the first viewport",
        abs(visibleCentre - viewportHeight * 0.625f) < 0.001f,
    )
    check("loading chrome cancels host width-fit", abs(layout.contentScale * hostScale - 1f) < 0.0001f)

    listOf(ordinary, predictedLoadingFootprint(1600, 800)!!).forEach { footprint ->
        val fit = viewportWidth / footprint.width
        val ordinaryLayout = continuousLoadingLayout(
            footprint.width.toFloat(),
            footprint.height.toFloat(),
            viewportWidth,
            viewportHeight,
        )
        val expectedCentre = minOf(footprint.height * fit, viewportHeight) * 0.625f
        check(
            "ordinary/wide loader stays visible ${footprint.width}x${footprint.height}",
            abs(ordinaryLayout.firstViewportHeight * fit * 0.625f - expectedCentre) < 0.001f,
        )
        check(
            "ordinary/wide chrome keeps screen size ${footprint.width}x${footprint.height}",
            abs(ordinaryLayout.contentScale * fit - 1f) < 0.0001f,
        )
    }
    val unsized = continuousLoadingLayout(0f, 0f, viewportWidth, viewportHeight)
    check("unsized loader has no height", unsized.firstViewportHeight == 0f)
    check("unsized loader has a safe scale", unsized.contentScale == 1f)
    val noViewport = continuousLoadingLayout(pageWidth, pageHeight, 0f, 0f)
    check("missing viewport falls back to the page", noViewport.firstViewportHeight == pageHeight)
    check("missing viewport keeps a safe scale", noViewport.contentScale == 1f)
    val invalid = continuousLoadingLayout(Float.NaN, Float.NaN, viewportWidth, viewportHeight)
    check("NaN geometry has no height", invalid.firstViewportHeight == 0f)
    check("NaN geometry keeps a safe scale", invalid.contentScale == 1f)
    val infinite = continuousLoadingLayout(Float.POSITIVE_INFINITY, pageHeight, viewportWidth, viewportHeight)
    check("infinite width falls back to the page", infinite.firstViewportHeight == pageHeight)
    check("infinite width keeps a safe scale", infinite.contentScale == 1f)

    check("loading icon is the master's replacement resource", LOADING_ICON_RESOURCE_NAME == "ic_houri")
    val vector = File("app/src/main/res/drawable/$LOADING_ICON_RESOURCE_NAME.xml").readText()
    check("master book/crystal vector is present", "M54,13 L61,25 L54,33 L47,25 Z" in vector)
    check("old pineapple path is not retained", "M51.945,44.686" !in vector)
    val loading = File("app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/HyoukanWebGpuLoading.kt").readText()
    check("Compose loading screen uses that exact resource", "R.drawable.ic_houri" in loading)
    check("Compose loading screen keeps the percentage", "loadingProgressPercent(progress)" in loading)
    check("Compose loading screen keeps the spin", "rotationZ = turn * 360f" in loading)
    val chrome = File(
        "app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/ReaderChromePages.kt",
    ).readText()
    check("continuous page consumes the loading geometry", "continuousLoadingLayout(" in chrome)
    check("continuous page caps chrome height", ".height(chromeHeight.dp)" in chrome)
    check("continuous page resolves the chrome frame", "loadingChromeHeight(" in chrome)
    check("unsized loader still frames the chrome in the viewport", loadingChromeHeight(unsized, 1920f) == 1920f)
    val shortPage = continuousLoadingLayout(1080f, 800f, 1080f, 1920f)
    check("measured loader keeps its first viewport", loadingChromeHeight(shortPage, 1920f) == 800f)
    check("missing viewport keeps the chrome frameless", loadingChromeHeight(unsized, 0f) == 0f)

    check("continuous page inverse-scales chrome", "scaleX = layout.contentScale" in chrome)
    check("continuous chrome measures before inverse scaling", ".wrapContentSize(unbounded = true)" in chrome)
    check("continuous chrome follows the content column", "continuousLoadingViewportWidth(" in chrome)
    check("continuous chrome reads the live column width", "forceColumnWidth" in chrome)

    check("full-width loading keeps the screen width", continuousLoadingViewportWidth(360f, 1080, 1080) == 360f)
    check("half-width loading uses the column width", continuousLoadingViewportWidth(360f, 1080, 540) == 180f)
    check("unknown column falls back to screen width", continuousLoadingViewportWidth(360f, 1080, 0) == 360f)
    check("unknown surface falls back to screen width", continuousLoadingViewportWidth(360f, 0, 540) == 360f)
    val padded = continuousLoadingLayout(pageWidth, pageHeight, 540f, viewportHeight)
    val paddedHostScale = 540f / pageWidth
    check(
        "padded loader remains in the first viewport",
        abs(padded.firstViewportHeight * paddedHostScale * 0.625f - viewportHeight * 0.625f) < 0.001f,
    )
    check("padded loader cancels its actual width fit", abs(padded.contentScale * paddedHostScale - 1f) < 0.0001f)

    val decode = File(
        "app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/WebGpuViewer.kt",
    ).readText()
    val streaming = decode.substringAfter("private suspend fun startStreamDecode").substringBefore("private suspend fun buildPage")
    check(
        "streaming header validation reserves the decoded aspect before final adoption",
        "reserveFeatureImageSize(page, width, height)" in streaming,
    )
}
