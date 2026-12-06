package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NovelPageLayoutTest {

    @Test
    fun `resettle parses the new positive screen total`() {
        NovelPageLayout.parseScreens("12") shouldBe 12
        NovelPageLayout.parseScreens(" 3 ") shouldBe 3
        NovelPageLayout.parseScreens("1") shouldBe 1
    }

    @Test
    fun `resettle rejects missing malformed and non positive totals`() {
        NovelPageLayout.parseScreens(null) shouldBe null
        NovelPageLayout.parseScreens("") shouldBe null
        NovelPageLayout.parseScreens("null") shouldBe null
        NovelPageLayout.parseScreens("garbage") shouldBe null
        NovelPageLayout.parseScreens("0") shouldBe null
        NovelPageLayout.parseScreens("-2") shouldBe null
        NovelPageLayout.parseScreens("1.5") shouldBe null
    }

    @Test
    fun `single-screen documents report a fully visible fraction`() {
        NovelPageLayout.PAGED_BRIDGE_SCRIPT.contains("if (self.screens < 2) return 1;") shouldBe true
        NovelScrollBridge.BRIDGE_SCRIPT.contains("if (max <= 0) return 1;") shouldBe true
        NovelContinuous.PROBE.contains("var f = h <= viewport ? 1 :") shouldBe true
    }
}
