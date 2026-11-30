package eu.kanade.tachiyomi.data.track.mangabaka

import io.kotest.matchers.shouldBe
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class MangaBakaSearchRequestTest {

    @Test
    fun `search includes novels instead of excluding them`() {
        val url = mangaBakaSearchUrl(
            "https://api.mangabaka.org/v1/series/search",
            "Apothecary Diaries",
        ).toHttpUrl()

        url.queryParameter("q") shouldBe "Apothecary Diaries"
        url.queryParameter("type_not") shouldBe null
        url.queryParameter("type") shouldBe null
        url.encodedPath shouldBe "/v1/series/search"
    }

    @Test
    fun `unicode and reserved characters survive the query`() {
        val url = mangaBakaSearchUrl(
            "https://api.mangabaka.org/v1/series/search",
            "薬屋のひとりごと & Kusuriya",
        ).toHttpUrl()

        url.queryParameter("q") shouldBe "薬屋のひとりごと & Kusuriya"
    }
}
