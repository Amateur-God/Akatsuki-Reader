package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NovelContinuousPageStatusTest {

    @Test
    fun `page status has independent DOMContentLoaded load resize fonts and image triggers`() {
        val script = NovelContinuous.PAGE_STATUS_SCRIPT

        script shouldContain "window.addEventListener('DOMContentLoaded', settle, { once: true });"
        script shouldContain "window.addEventListener('load', settle, { once: true });"
        script shouldContain "window.addEventListener('resize', report);"
        script shouldContain "document.fonts.ready.then(report, report);"
        script shouldContain "document.images[i].decode()"
        // Ordinary scroll reporting is driven by NovelWebViewer.scheduleContinuousProbe; the
        // document-side settling triggers above cover totals changed by layout and late resources.
    }

    @Test
    fun `page status evaluates after parsing not only while loading`() {
        NovelContinuous.PAGE_STATUS_SCRIPT shouldContain "if (document.readyState !== 'loading')"
        NovelContinuous.PAGE_STATUS_SCRIPT shouldContain "settle();"
    }

    @Test
    fun `page status observes first segment insertion when lifecycle already passed`() {
        val script = NovelContinuous.PAGE_STATUS_SCRIPT

        script shouldContain "typeof MutationObserver !== 'undefined'"
        script shouldContain "!document.querySelector('.kmk-seg')"
        script shouldContain "new MutationObserver"
        script shouldContain "if (!document.querySelector('.kmk-seg')) return;"
        script shouldContain "segmentObserver.disconnect();"
        script shouldContain "settle();"
        script shouldContain "{ childList: true, subtree: true }"
    }

    @Test
    fun `page status observes the real section class and measurement source`() {
        val script = NovelContinuous.PAGE_STATUS_SCRIPT

        script shouldContain "document.querySelectorAll('.kmk-seg')"
        script shouldContain "KmkChapterPage.onContinuous"
        script shouldContain "page.pf"
        script shouldContain "page.n"
        NovelContinuous.SEGMENT_CLASS shouldBe "kmk-seg"
    }

    @Test
    fun `appended prepended trimmed sections do not trigger observer again`() {
        // The observer disconnects after first insertion. Continuous window growth is measured by
        // ordinary probes and page-status layout/font/image reports, not a full-DOM rescan per
        // mutation. The initial observer only bridges an early `complete` document.
        val script = NovelContinuous.PAGE_STATUS_SCRIPT
        script shouldContain "if (!document.querySelector('.kmk-seg')) return;"
        script shouldContain "segmentObserver.disconnect();"
        // There is no persistent observer registration in append/prepend scripts.
        NovelContinuous.appendScript(html = "x", position = 1, url = "x").contains("MutationObserver") shouldBe false
        NovelContinuous.trimScript(position = 1, compensate = false).contains("MutationObserver") shouldBe false
    }
}
