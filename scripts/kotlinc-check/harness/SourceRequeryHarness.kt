import eu.kanade.tachiyomi.ui.reader.loader.MAX_SOURCE_REQUERIES
import eu.kanade.tachiyomi.ui.reader.loader.SourceRequeryAttempts
import eu.kanade.tachiyomi.ui.reader.loader.sourceRequeryCacheKeys

private fun check(name: String, expected: Any?, actual: Any?) {
    if (expected != actual) {
        println("FAIL  $name: expected=$expected actual=$actual")
        throw AssertionError(name)
    }
    println("PASS  $name: expected=$expected actual=$actual")
}

fun main() {
    check("ordinary page evicts its one source key", listOf("https://img/1"), sourceRequeryCacheKeys("https://img/1"))
    check(
        "split page evicts segment and parent",
        listOf("https://img/1#segment-2", "https://img/1"),
        sourceRequeryCacheKeys("https://img/1#segment-2"),
    )
    check("missing URL has no cache deletion", emptyList<String>(), sourceRequeryCacheKeys(null))
    check("empty URL has no cache deletion", emptyList<String>(), sourceRequeryCacheKeys(""))
    check("requery is a one-shot budget", 1, MAX_SOURCE_REQUERIES)

    val attempts = SourceRequeryAttempts()
    check("first corrupt result may requery", 1, attempts.claim("7:3"))
    check("same stable key cannot requery twice", null, attempts.claim("7:3"))
    check("a different page has its own budget", 1, attempts.claim("7:4"))
    check("another chapter has its own budget", 1, attempts.claim("8:3"))

    // The budget lives beside the viewer, not on ViewerReaderPage. Reusing the same stable key here
    // models the stuck ladder replacing the shell: the replacement cannot obtain another request.
    check("a rebuilt shell cannot reset the budget", null, attempts.claim("7:3"))
    attempts.unclaim("7:4")
    check("a refused loader request does not spend the budget", 1, attempts.claim("7:4"))
}
