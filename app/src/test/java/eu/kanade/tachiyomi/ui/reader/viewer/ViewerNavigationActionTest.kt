package eu.kanade.tachiyomi.ui.reader.viewer

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class ViewerNavigationActionTest {

    @Test
    fun `menu is never reversed`() {
        viewerNavigationAction(ViewerNavigationRegionType.MENU, isReversed = false) shouldBe ViewerNavigationAction.MENU
        viewerNavigationAction(ViewerNavigationRegionType.MENU, isReversed = true) shouldBe ViewerNavigationAction.MENU
    }

    @Test
    fun `named previous and next zones follow reading direction exactly once`() {
        viewerNavigationAction(ViewerNavigationRegionType.PREV, isReversed = false) shouldBe ViewerNavigationAction.BACKWARD
        viewerNavigationAction(ViewerNavigationRegionType.NEXT, isReversed = false) shouldBe ViewerNavigationAction.FORWARD
        viewerNavigationAction(ViewerNavigationRegionType.PREV, isReversed = true) shouldBe ViewerNavigationAction.BACKWARD
        viewerNavigationAction(ViewerNavigationRegionType.NEXT, isReversed = true) shouldBe ViewerNavigationAction.FORWARD
    }

    @Test
    fun `left zone follows reading direction`() {
        viewerNavigationAction(ViewerNavigationRegionType.LEFT, isReversed = false) shouldBe ViewerNavigationAction.BACKWARD
        viewerNavigationAction(ViewerNavigationRegionType.LEFT, isReversed = true) shouldBe ViewerNavigationAction.FORWARD
    }

    @Test
    fun `right zone follows reading direction`() {
        viewerNavigationAction(ViewerNavigationRegionType.RIGHT, isReversed = false) shouldBe ViewerNavigationAction.FORWARD
        viewerNavigationAction(ViewerNavigationRegionType.RIGHT, isReversed = true) shouldBe ViewerNavigationAction.BACKWARD
    }

    @Test
    fun `left right reversal is not applied again to named previous and next zones`() {
        viewerNavigationAction(ViewerNavigationRegionType.LEFT, isReversed = true) shouldBe ViewerNavigationAction.FORWARD
        viewerNavigationAction(ViewerNavigationRegionType.RIGHT, isReversed = true) shouldBe ViewerNavigationAction.BACKWARD
        viewerNavigationAction(ViewerNavigationRegionType.PREV, isReversed = true) shouldBe ViewerNavigationAction.BACKWARD
        viewerNavigationAction(ViewerNavigationRegionType.NEXT, isReversed = true) shouldBe ViewerNavigationAction.FORWARD
    }
}
