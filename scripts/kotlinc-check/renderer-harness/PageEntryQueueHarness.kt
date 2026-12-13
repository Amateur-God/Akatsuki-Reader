import ca.mpreg.webgpuviewer.viewer.PageEntryAnimation
import ca.mpreg.webgpuviewer.viewer.PageEntryQueue
import ca.mpreg.webgpuviewer.viewer.pageEntryDurationMs

/**
 * Executes the real page-entry queue and duration scaling: pages wait in admission order, one
 * entry runs at a time, the page being read jumps ahead, the queue is bounded, and a page that
 * left the render walk is dropped. The duration scale is the setting's own timing rule.
 */
fun main() {
    val status = try {
        val queue = PageEntryQueue<String>()
        check(queue.enqueue("a")) { "a must be admitted" }
        check(queue.enqueue("b")) { "b must be admitted" }
        check(queue.enqueue("c")) { "c must be admitted" }
        check(queue.poll() == "a") { "the first page runs first" }
        check(queue.poll() == "b") { "the second page runs second" }
        check(queue.poll() == "c") { "the third page runs third" }
        check(queue.poll() == null) { "an empty queue starts nothing" }
        println("ok: pages wait in admission order, one at a time")

        queue.enqueue("a")
        queue.enqueue("b")
        check(queue.enqueueFirst("now")) { "the current page must jump the queue" }
        check(queue.poll() == "now") { "the current page runs first" }
        check(queue.poll() == "a") { "the rest keep their order" }
        check(queue.poll() == "b") { "the rest keep their order" }
        println("ok: the page being read jumps the queue")

        queue.enqueue("a")
        check(!queue.enqueue("a")) { "a page must not wait twice" }
        check(!queue.enqueueFirst("a")) { "a page must not wait twice" }
        check(queue.poll() == "a") { "waiting once is enough" }
        check(queue.poll() == null) { "no duplicate was left behind" }
        println("ok: a page waits at most once")

        val bounded = PageEntryQueue<String>(limit = 2)
        check(bounded.enqueue("a")) { "room for a" }
        check(bounded.enqueue("b")) { "room for b" }
        check(!bounded.enqueue("c")) { "the queue must be bounded" }
        check(bounded.poll() == "a") { "a runs first" }
        check(bounded.enqueue("c")) { "a finished, so c fits" }
        println("ok: the queue is bounded and drains in order")

        queue.enqueue("a")
        queue.enqueue("b")
        queue.enqueue("c")
        val walked = setOf("a", "c")
        queue.retain { it in walked }
        check(queue.poll() == "a") { "a is still waiting" }
        check(queue.poll() == "c") { "c is still waiting" }
        check(queue.poll() == null) { "b left the walk and must be dropped" }
        println("ok: a page that left the render walk is dropped")

        queue.enqueue("a")
        queue.clear()
        check(queue.isEmpty) { "clear empties the queue" }
        check(queue.poll() == null) { "clear leaves nothing to start" }
        println("ok: clear drops everything")

        for (style in PageEntryAnimation.entries) {
            val base = pageEntryDurationMs(style, 1f)
            check(base == pageEntryDurationMs(style)) { "$style: 1x must be the style's own timing" }
            check(pageEntryDurationMs(style, 2f) == base * 2) { "$style: 2x must double" }
            check(pageEntryDurationMs(style, 0.5f) == (base / 2).coerceAtLeast(1)) {
                "$style: 0.5x must halve"
            }
            check(pageEntryDurationMs(style, 0f) == 1) { "$style: a zero scale is instant, never zero" }
            check(pageEntryDurationMs(style, Float.NaN) == base) { "$style: a bad scale keeps the timing" }
        }
        println("ok: the duration scale multiplies each style's own timing")

        0
    } catch (error: Throwable) {
        error.printStackTrace()
        1
    }
    kotlin.system.exitProcess(status)
}
