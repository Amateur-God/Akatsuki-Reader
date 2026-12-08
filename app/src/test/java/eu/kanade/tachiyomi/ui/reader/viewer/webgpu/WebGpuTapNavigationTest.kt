package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.File

/**
 * Source-level integration guard for the Android/Compose tap callback. The offline
 * WebGpuTapNavigationHarness executes the corresponding production path on the JVM.
 */
@Execution(ExecutionMode.CONCURRENT)
class WebGpuTapNavigationTest {

    private val viewer = source(WEBGPU_VIEWER)
    private val onTap = viewer.substringAfter("onTap = { offset ->").substringBefore("onLongTap =")

    @Test
    fun `tap callback uses shared reading direction exactly once`() {
        onTap shouldContain "navigation.actionOf(navigation.getAction(PointF(offset.x, offset.y)))"
        onTap shouldContain "ViewerNavigationAction.FORWARD -> moveForward()"
        onTap shouldContain "ViewerNavigationAction.BACKWARD -> moveBackward()"
        onTap shouldNotContain "NavigationRegion.LEFT ->"
        onTap shouldNotContain "NavigationRegion.RIGHT ->"
    }

    @Test
    fun `physical movement methods own the only spread reversal`() {
        val moveForward = viewer.substringAfter("override fun moveForward()").lineSequence().first()
        val moveBackward = viewer.substringAfter("override fun moveBackward()").lineSequence().first()
        val moveRight = viewer.substringAfter("protected open fun moveRight()").substringBefore("protected open fun moveLeft()")
        val moveLeft = viewer.substringAfter("protected open fun moveLeft()").substringBefore("/** Target anchor page")

        moveForward shouldContain "if (isReversed) moveLeft() else moveRight()"
        moveBackward shouldContain "if (isReversed) moveRight() else moveLeft()"
        moveRight shouldContain "navigateSpread(if (isReversed) -1 else 1)"
        moveLeft shouldContain "navigateSpread(if (isReversed) 1 else -1)"
    }

    private fun source(relativePath: String): String {
        val fromAppModule = File(relativePath)
        val fromRepositoryRoot = File("app/$relativePath")
        return when {
            fromAppModule.exists() -> fromAppModule
            fromRepositoryRoot.exists() -> fromRepositoryRoot
            else -> error("Cannot locate $relativePath")
        }.readText()
    }

    private companion object {
        const val WEBGPU_VIEWER =
            "src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/webgpu/upstream/WebGpuViewer.kt"
    }
}
