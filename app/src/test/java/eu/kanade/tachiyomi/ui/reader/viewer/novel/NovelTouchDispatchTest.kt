package eu.kanade.tachiyomi.ui.reader.viewer.novel

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NovelTouchDispatchTest {

    @Test
    fun `gesture consumed events are still offered to native view handling`() {
        val seen = mutableListOf<String>()

        NovelTouchDispatch.dispatch(
            event = "tap",
            gestureDetectorOnTouchEvent = {
                seen += "gesture:$it"
                true
            },
            viewOnTouchEvent = {
                seen += "view:$it"
                false
            },
        ) shouldBe true

        seen shouldContainExactly listOf("gesture:tap", "view:tap")
    }

    @Test
    fun `dispatch order and both consumed answers are preserved`() {
        val seen = mutableListOf<String>()

        NovelTouchDispatch.dispatch(
            event = Unit,
            gestureDetectorOnTouchEvent = {
                seen += "gesture"
                false
            },
            viewOnTouchEvent = {
                seen += "view"
                true
            },
        ) shouldBe true

        seen shouldContainExactly listOf("gesture", "view")
    }

    @Test
    fun `unconsumed event is not claimed`() {
        NovelTouchDispatch.dispatch(
            event = Unit,
            gestureDetectorOnTouchEvent = { false },
            viewOnTouchEvent = { false },
        ) shouldBe false
    }

    @Test
    fun `gesture and native consumers receive complete event streams`() {
        val events = listOf("down", "move", "move", "up", "cancel")
        val gestureSeen = mutableListOf<String>()
        val viewSeen = mutableListOf<String>()

        events.forEach { event ->
            NovelTouchDispatch.dispatch(
                event = event,
                gestureDetectorOnTouchEvent = {
                    gestureSeen += it
                    it == "down"
                },
                viewOnTouchEvent = {
                    viewSeen += it
                    false
                },
            )
        }

        gestureSeen shouldContainExactly events
        viewSeen shouldContainExactly events
    }

    @Test
    fun `native view is not called when event was not received`() {
        // There is no conditional skipping inside dispatch: every event offered to it reaches both
        // consumers, which is what keeps down/move/up sequences intact.
        val viewSeen = mutableListOf<Int>()
        repeat(3) { event ->
            NovelTouchDispatch.dispatch(
                event = event,
                gestureDetectorOnTouchEvent = { event == 0 },
                viewOnTouchEvent = {
                    viewSeen += it
                    false
                },
            )
        }
        viewSeen shouldContainExactly listOf(0, 1, 2)
    }
}
