package eu.kanade.tachiyomi.ui.manga

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class SequelPrequelLibraryMatchingTest {

    @Test
    fun `an exact title coincidence is not an in-library match`() {
        // The caller has already found another series with the same displayed title. What matters
        // is whether its source + url or tracker identity names this related series, not its name.
        val snapshot = SequelPrequelLibrarySnapshot(
            sourceReferences = listOf(SequelPrequelSourceReference(sourceId = 7, url = "manga-version", mangaId = 1)),
            trackedReferences = listOf(SequelPrequelTrackedReference(trackerId = 3, remoteId = 100, mangaId = 1)),
        )

        matchingSequelPrequelMangaId(
            url = "novel-version",
            trackerId = 3,
            trackerRemoteId = 200,
            sourceId = 7,
            snapshot = snapshot,
        ) shouldBe null
    }

    @Test
    fun `another same-named tracked series does not satisfy the related tracker id`() {
        val snapshot = SequelPrequelLibrarySnapshot(
            trackedReferences = listOf(SequelPrequelTrackedReference(trackerId = 3, remoteId = 100, mangaId = 1)),
        )

        matchingSequelPrequelMangaId(
            url = "https://tracker.example/manga/200",
            trackerId = 3,
            trackerRemoteId = 200,
            sourceId = 7,
            snapshot = snapshot,
        ) shouldBe null
    }

    @Test
    fun `same source and url identifies the library entry without using title`() {
        val snapshot = SequelPrequelLibrarySnapshot(
            sourceReferences = listOf(SequelPrequelSourceReference(sourceId = 7, url = "/manga/42", mangaId = 912)),
        )

        matchingSequelPrequelMangaId(
            url = "/manga/42",
            trackerId = null,
            trackerRemoteId = null,
            sourceId = 7,
            snapshot = snapshot,
        ) shouldBe 912
    }

    @Test
    fun `same url on another source is a different series`() {
        val snapshot = SequelPrequelLibrarySnapshot(
            sourceReferences = listOf(SequelPrequelSourceReference(sourceId = 8, url = "/manga/42", mangaId = 912)),
        )

        matchingSequelPrequelMangaId(
            url = "/manga/42",
            trackerId = null,
            trackerRemoteId = null,
            sourceId = 7,
            snapshot = snapshot,
        ) shouldBe null
    }

    @Test
    fun `same source with a different url is a different series`() {
        val snapshot = SequelPrequelLibrarySnapshot(
            sourceReferences = listOf(SequelPrequelSourceReference(sourceId = 7, url = "/manga/43", mangaId = 912)),
        )

        matchingSequelPrequelMangaId(
            url = "/manga/42",
            trackerId = null,
            trackerRemoteId = null,
            sourceId = 7,
            snapshot = snapshot,
        ) shouldBe null
    }

    @Test
    fun `matching tracker id and remote series id identifies the library entry`() {
        val snapshot = SequelPrequelLibrarySnapshot(
            trackedReferences = listOf(
                SequelPrequelTrackedReference(trackerId = 3, remoteId = 100, mangaId = 1),
                SequelPrequelTrackedReference(trackerId = 3, remoteId = 200, mangaId = 2),
            ),
        )

        matchingSequelPrequelMangaId(
            url = "https://tracker.example/manga/200/Title",
            trackerId = 3,
            trackerRemoteId = 200,
            sourceId = 7,
            snapshot = snapshot,
        ) shouldBe 2
    }

    @Test
    fun `remote id zero does not collide with an unbound tracker row`() {
        val snapshot = SequelPrequelLibrarySnapshot(
            trackedReferences = listOf(SequelPrequelTrackedReference(trackerId = 3, remoteId = 0, mangaId = 1)),
        )

        matchingSequelPrequelMangaId(
            url = "https://tracker.example/manga/200",
            trackerId = 3,
            trackerRemoteId = 200,
            sourceId = null,
            snapshot = snapshot,
        ) shouldBe null
    }

    @Test
    fun `remote id on another tracker does not match`() {
        val snapshot = SequelPrequelLibrarySnapshot(
            trackedReferences = listOf(SequelPrequelTrackedReference(trackerId = 4, remoteId = 200, mangaId = 1)),
        )

        matchingSequelPrequelMangaId(
            url = "https://tracker.example/manga/200",
            trackerId = 3,
            trackerRemoteId = 200,
            sourceId = null,
            snapshot = snapshot,
        ) shouldBe null
    }

    @Test
    fun `exact remote url on the same tracker matches when no numeric remote id is available`() {
        val snapshot = SequelPrequelLibrarySnapshot(
            trackedReferences = listOf(
                SequelPrequelTrackedReference(
                    trackerId = 3,
                    remoteId = 0,
                    mangaId = 42,
                    remoteUrl = "https://tracker.example/manga/200",
                ),
            ),
        )

        matchingSequelPrequelMangaId(
            url = "https://tracker.example/manga/200",
            trackerId = 3,
            trackerRemoteId = null,
            sourceId = null,
            snapshot = snapshot,
        ) shouldBe 42
    }

    @Test
    fun `remote url matching is exact not a substring or another tracker`() {
        val snapshot = SequelPrequelLibrarySnapshot(
            trackedReferences = listOf(
                SequelPrequelTrackedReference(
                    trackerId = 3,
                    remoteId = 0,
                    mangaId = 42,
                    remoteUrl = "https://tracker.example/manga/200",
                ),
            ),
        )

        matchingSequelPrequelMangaId(
            url = "https://tracker.example/manga/200/Title",
            trackerId = 3,
            trackerRemoteId = null,
            sourceId = null,
            snapshot = snapshot,
        ) shouldBe null
        matchingSequelPrequelMangaId(
            url = "https://tracker.example/manga/200",
            trackerId = 4,
            trackerRemoteId = null,
            sourceId = null,
            snapshot = snapshot,
        ) shouldBe null
    }

    @Test
    fun `blank urls do not match but a verified remote id still can`() {
        val snapshot = SequelPrequelLibrarySnapshot(
            sourceReferences = listOf(SequelPrequelSourceReference(sourceId = 7, url = "", mangaId = 1)),
            trackedReferences = listOf(SequelPrequelTrackedReference(trackerId = 3, remoteId = 200, mangaId = 2)),
        )

        matchingSequelPrequelMangaId("", null, null, 7, snapshot) shouldBe null
        matchingSequelPrequelMangaId("", 3, 200, 7, snapshot) shouldBe 2
    }

    @Test
    fun `url matching remains source identity not case-folded title matching`() {
        val snapshot = SequelPrequelLibrarySnapshot(
            sourceReferences = listOf(SequelPrequelSourceReference(sourceId = 7, url = "/Manga/42", mangaId = 1)),
        )

        matchingSequelPrequelMangaId("/manga/42", null, null, 7, snapshot) shouldBe null
    }

    @Test
    fun `render key uses relation and url identity never title`() {
        sequelPrequelEntryKey("PREQUEL", "/manga/42") shouldBe "PREQUEL\u0000/manga/42"
    }

    @Test
    fun `a library entry opens even when the entry is a web novel`() {
        sequelPrequelAction(inLibrary = true, isWebNovel = true) shouldBe SequelPrequelAction.OPEN_LIBRARY
        sequelPrequelAction(inLibrary = true, isWebNovel = false) shouldBe SequelPrequelAction.OPEN_LIBRARY
    }

    @Test
    fun `a web novel outside the library opens in the browser`() {
        sequelPrequelAction(inLibrary = false, isWebNovel = true) shouldBe SequelPrequelAction.OPEN_BROWSER
    }

    @Test
    fun `an ordinary entry outside the library goes to global search`() {
        sequelPrequelAction(inLibrary = false, isWebNovel = false) shouldBe SequelPrequelAction.GLOBAL_SEARCH
    }
}
