import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelTouchDispatch

fun main() {
    val checks = mutableListOf<Pair<String, Boolean>>()

    fun check(name: String, actual: Boolean, expected: Boolean = true) {
        checks += name to (actual == expected)
        println("${if (actual == expected) "ok" else "FAIL"}: $name expected=$expected actual=$actual")
    }

    run {
        val seen = mutableListOf<String>()
        val returned = NovelTouchDispatch.dispatch(
            event = "tap",
            gestureDetectorOnTouchEvent = { seen += "gesture:$it"; true },
            viewOnTouchEvent = { seen += "view:$it"; false },
        )
        check("gesture-consumed events still reach the view", seen == listOf("gesture:tap", "view:tap"))
        check("gesture-consumed result is preserved", returned)
    }

    run {
        val seen = mutableListOf<String>()
        val returned = NovelTouchDispatch.dispatch(
            event = "down",
            gestureDetectorOnTouchEvent = { seen += "gesture"; true },
            viewOnTouchEvent = { seen += "view"; false },
        )
        check("either consumer can claim the event", returned)
        check("callbacks run in dispatch order", seen == listOf("gesture", "view"))
    }

    check(
        "view-consumed result is preserved",
        NovelTouchDispatch.dispatch(
            event = Unit,
            gestureDetectorOnTouchEvent = { false },
            viewOnTouchEvent = { true },
        ),
    )
    check(
        "unconsumed event is not claimed",
        NovelTouchDispatch.dispatch(
            event = Unit,
            gestureDetectorOnTouchEvent = { false },
            viewOnTouchEvent = { false },
        ),
        expected = false,
    )

    val stream = listOf("down", "move", "up")
    val gestureSeen = mutableListOf<String>()
    val viewSeen = mutableListOf<String>()
    stream.forEach { event ->
        NovelTouchDispatch.dispatch(
            event = event,
            gestureDetectorOnTouchEvent = { gestureSeen += it; it == "down" },
            viewOnTouchEvent = { viewSeen += it; false },
        )
    }
    check("gesture detector receives complete stream", gestureSeen == stream)
    check("view receives complete stream", viewSeen == stream)

    if (checks.any { !it.second }) error("FAILED: ${checks.filterNot { it.second }.map { it.first }}")
    println("ALL PASS")
}
