// Assertions for MangaBaka's public series-search request.
import eu.kanade.tachiyomi.data.track.mangabaka.mangaBakaSearchUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
}

fun main() {
    val url = mangaBakaSearchUrl("https://api.mangabaka.org/v1/series/search", "Apothecary Diaries")
    val parsed = url.toHttpUrl()

    check("query is preserved", parsed.queryParameter("q"), "Apothecary Diaries")
    check("novels are not excluded", parsed.queryParameter("type_not"), null)
    check("no media-type filter is added", parsed.queryParameter("type"), null)
    check("path stays on series search", parsed.encodedPath, "/v1/series/search")

    val encoded = mangaBakaSearchUrl("https://api.mangabaka.org/v1/series/search", "薬屋のひとりごと & Kusuriya").toHttpUrl()
    check("non-ASCII and reserved characters round-trip", encoded.queryParameter("q"), "薬屋のひとりごと & Kusuriya")

    println(if (failures == 0) "\nALL PASS" else "\n$failures FAILURES")
    if (failures > 0) kotlin.system.exitProcess(1)
}
