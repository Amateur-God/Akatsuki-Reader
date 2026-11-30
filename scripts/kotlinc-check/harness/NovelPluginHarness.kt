// Assertions for the real novel-plugin JSON mapping. Run via:
// bash scripts/kotlinc-check/run-harness.sh NovelPlugin
import eu.kanade.tachiyomi.data.novel.NovelPluginCodec

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
}

fun main() {
    val html = NovelPluginCodec.pages(
        json = "\"<html><body><img src='../images/plate.jpg'></body></html>\"",
        chapterUrl = "https://example.test/books/one/chapter/2",
    ).single()

    check("plugin chapter supplies the document base", html.baseHref, "https://example.test/books/one/chapter/2")
    check("ordinary HTML is untouched", html.text, "<html><body><img src='../images/plate.jpg'></body></html>")

    val relative = NovelPluginCodec.pages(
        json = "\"<p>Chapter</p>\"",
        chapterUrl = "/books/one/chapter/2",
    ).single()
    check("a relative chapter keeps its source-owned base", relative.baseHref, "/books/one/chapter/2")

    val siteRelative = NovelPluginCodec.pages(
        json = "\"<p>Chapter</p>\"",
        chapterUrl = "chapter/2",
        siteUrl = "https://example.test/books/one/",
    ).single()
    check("the plugin site resolves a relative chapter base", siteRelative.baseHref, "https://example.test/books/one/chapter/2")

    val image = NovelPluginCodec.pages(
        json = "\"  https://cdn.example.test/plates/one.jpg?x=1  \"",
        chapterUrl = "https://example.test/chapter/2",
    ).single()
    check(
        "a whole-document image URL becomes an image element",
        image.text,
        "<img src=\"https://cdn.example.test/plates/one.jpg?x=1\" alt=\"\">",
    )

    val escaped = NovelPluginCodec.pages(
        json = "\"https://cdn.example.test/plate.jpg?a=1&b=2\"",
        chapterUrl = "https://example.test/chapter/2",
    ).single()
    check("image attributes are escaped", escaped.text, "<img src=\"https://cdn.example.test/plate.jpg?a=1&amp;b=2\" alt=\"\">")

    val array = NovelPluginCodec.pages(
        json = "[\"<p>Before</p>\",\"https://cdn.example.test/two.webp\",\"<p>After</p>\"]",
        chapterUrl = "https://example.test/chapter/2",
    )
    check("an illustration can sit between text documents", array[1].text, "<img src=\"https://cdn.example.test/two.webp\" alt=\"\">")
    check("surrounding prose stays prose", array.map { it.text }, listOf("<p>Before</p>", array[1].text, "<p>After</p>"))

    val prose = NovelPluginCodec.pages(
        json = "\"Read https://example.test/chapter/next for the next chapter\"",
        chapterUrl = "https://example.test/chapter/1",
    ).single()
    check("URLs inside prose are not turned into images", prose.text, "Read https://example.test/chapter/next for the next chapter")

    val notAnImage = NovelPluginCodec.pages(
        json = "\"https://example.test/chapter/next\"",
        chapterUrl = "https://example.test/chapter/1",
    ).single()
    check("a bare non-image URL stays a link-shaped text document", notAnImage.text, "https://example.test/chapter/next")

    println(if (failures == 0) "\nALL PASS" else "\n$failures FAILURES")
    if (failures > 0) kotlin.system.exitProcess(1)
}
