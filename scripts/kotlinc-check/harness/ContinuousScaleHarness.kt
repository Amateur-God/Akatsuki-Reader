// Runs the REAL Android-free continuous page-scale formula from TileRenderer's draw path.

import ca.mpreg.webgpuviewer.renderer.continuousPageScaleAtZoom1
import ca.mpreg.webgpuviewer.viewer.continuousComposeLeft
import java.io.File

private var failures = 0

private fun check(label: String, condition: Boolean) {
    if (!condition) {
        failures++
        println("FAIL: $label")
    } else {
        println("ok: $label")
    }
}

fun main() {
    val contentScale = continuousPageScaleAtZoom1(contentWidth = 900f, cropWidth = 1000)
    val destinationScale = 1080f / 1000f
    check("zoom 1 uses content width", contentScale == 0.9f)
    check("destination width would give a different scale", contentScale != destinationScale)

    val defaultScale = continuousPageScaleAtZoom1(contentWidth = 1080f, cropWidth = 1000)
    check("contentWidth's destination-width fallback preserves upstream scale", defaultScale == destinationScale)

    val croppedScale = continuousPageScaleAtZoom1(contentWidth = 900f, cropWidth = 500)
    check("the cropped content fills content width at zoom 1", croppedScale == 1.8f)
    check("zoom multiplies the content-width scale exactly as before", contentScale * 2f == 1.8f)

    val continuous = File(
        "external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/viewer/ImageViewerContinuousState.kt",
    ).readText()
    check(
        "live Compose placement uses the same content-width scale as GPU capture",
        "continuousPageScaleAtZoom1(contentWidth, page.width)" in continuous,
    )
    check(
        "a side-padded Compose page starts at the centered column's left edge",
        continuousComposeLeft(anchorX = 540f, scale = 1f, contentWidth = 540f) == 270f,
    )
    check(
        "live Compose placement uses content width for its horizontal origin",
        "left = composeLeft(anchorX, s, contentWidth)" in continuous,
    )
    check(
        "GPU Compose placement uses the same content-width origin",
        "composeLeft(anchorX, s.scale, contentWidth)" in continuous,
    )

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
