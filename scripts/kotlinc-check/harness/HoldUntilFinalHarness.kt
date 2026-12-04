import ca.mpreg.webgpuviewer.viewer.HoldStage
import ca.mpreg.webgpuviewer.viewer.shouldHoldUntilFinal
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

fun main() {
    check("the first loading frame draws", !shouldHoldUntilFinal(HoldStage.Loading, null))
    check("loading progress is never held", !shouldHoldUntilFinal(HoldStage.Loading, HoldStage.Loading))
    check("a loading stage becoming fast draws", !shouldHoldUntilFinal(HoldStage.Fast, HoldStage.Loading))
    check("a repeated fast frame is held", shouldHoldUntilFinal(HoldStage.Fast, HoldStage.Fast))
    check("a fast stage becoming final draws", !shouldHoldUntilFinal(HoldStage.Final, HoldStage.Fast))
    check("the final stage is never held", !shouldHoldUntilFinal(HoldStage.Final, HoldStage.Final))
    check("a final stage returning to loading draws", !shouldHoldUntilFinal(HoldStage.Loading, HoldStage.Final))

    var shown: HoldStage? = null
    val progressFramesDrawn = List(5) {
        val stage = HoldStage.Loading
        val held = shouldHoldUntilFinal(stage, shown)
        if (!held) shown = stage
        !held
    }
    check("every animated loading update reaches the screen", progressFramesDrawn.all { it })

    val state = File(
        "external/webgpuviewer-houri/library/src/main/java/ca/mpreg/webgpuviewer/viewer/ImageViewerState.kt",
    ).readText()
    check(
        "the real render loop delegates its hold decision to this policy",
        "if (shouldHoldUntilFinal(stage, shown)) return true" in state,
    )

    if (failures > 0) {
        println("FAILURES: $failures")
        kotlin.system.exitProcess(1)
    }
    println("ALL PASS")
}
