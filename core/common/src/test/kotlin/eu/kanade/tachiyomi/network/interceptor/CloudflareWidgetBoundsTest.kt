package eu.kanade.tachiyomi.network.interceptor

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class CloudflareWidgetBoundsTest {

    @Test
    fun `valid widget bounds are parsed`() {
        CloudflareWidgetBounds.parse("widget:12,340,300,65") shouldBe
            CloudflareWidgetBounds(left = 12f, top = 340f, width = 300f, height = 65f)
        CloudflareWidgetBounds.parse("widget: 12.5, 34, 300.25, 65.5") shouldBe
            CloudflareWidgetBounds(left = 12.5f, top = 34f, width = 300.25f, height = 65.5f)
    }

    @Test
    fun `malformed events are rejected`() {
        CloudflareWidgetBounds.parse("interactiveBegin") shouldBe null
        CloudflareWidgetBounds.parse("widget:1,2,3") shouldBe null
        CloudflareWidgetBounds.parse("widget:1,2,3,4,5") shouldBe null
        CloudflareWidgetBounds.parse("widget:a,b,c,d") shouldBe null
        CloudflareWidgetBounds.parse("widget:0,0,5,5") shouldBe null
        CloudflareWidgetBounds.parse("widget:0,0,99999,50") shouldBe null
        CloudflareWidgetBounds.parse("widget:NaN,0,300,65") shouldBe null
        CloudflareWidgetBounds.parse("widget:0,Infinity,300,65") shouldBe null
        CloudflareWidgetBounds.parse("widget:0,0,300,65junk") shouldBe null
    }
}
