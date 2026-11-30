package mihon.feature.libraryimport.domain

import eu.kanade.tachiyomi.data.track.core.TrackerId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.domain.importer.model.ImportEntry
import tachiyomi.domain.importer.model.ImportSession
import tachiyomi.domain.importer.model.ImportTrackingLink

@Execution(ExecutionMode.CONCURRENT)
class ImportCoverEnrichmentTest {

    private fun entry(
        id: String,
        coverUrl: String? = null,
        remoteId: Long? = id.toLongOrNull(),
    ) = ImportEntry(
        id = id,
        title = "Entry $id",
        coverUrl = coverUrl,
        trackingLinks = listOfNotNull(
            remoteId?.let {
                ImportTrackingLink(trackerId = TrackerId.MANGABAKA, remoteId = it)
            },
        ),
    )

    private fun session(entries: List<ImportEntry>, sourceId: String = "mangabaka") = ImportSession(
        id = "session",
        name = "export.json",
        sourceId = sourceId,
        createdAt = 1L,
        entries = entries,
    )

    @Test
    fun `only missing covers are fetched and persisted`() = runTest {
        val fetched = mutableListOf<Long>()
        val saved = mutableListOf<Triple<String, String, String>>()

        ImportCoverEnrichment.enrich(
            session = session(listOf(entry("1", coverUrl = "https://cdn/one.jpg"), entry("2"))),
            fetchCover = { id ->
                fetched += id
                "https://cdn/$id.jpg"
            },
            saveCover = { sessionId, entryId, url -> saved += Triple(sessionId, entryId, url) },
        )

        fetched shouldBe listOf(2L)
        saved shouldBe listOf(Triple("session", "2", "https://cdn/2.jpg"))
    }

    @Test
    fun `a failed lookup does not stop later covers`() = runTest {
        val saved = mutableListOf<String>()
        val errors = mutableListOf<Long>()

        ImportCoverEnrichment.enrich(
            session = session(listOf(entry("1"), entry("2", remoteId = null), entry("3"))),
            fetchCover = { id ->
                if (id == 1L) throw java.io.IOException("offline")
                "https://cdn/$id.jpg"
            },
            saveCover = { _, entryId, _ -> saved += entryId },
            onError = { id, _ -> errors += id },
        )

        errors shouldBe listOf(1L)
        saved shouldBe listOf("3")
    }

    @Test
    fun `non MangaBaka sessions and complete covers do no network work`() = runTest {
        var calls = 0
        val covered = session(listOf(entry("1", coverUrl = "https://cdn/one.jpg")))
        ImportCoverEnrichment.hasMissingCovers(covered).shouldBeFalse()
        ImportCoverEnrichment.hasMissingCovers(session(listOf(entry("1")), sourceId = "other")).shouldBeFalse()

        ImportCoverEnrichment.enrich(
            session = session(listOf(entry("1")), sourceId = "other"),
            fetchCover = {
                calls++
                null
            },
            saveCover = { _, _, _ -> calls++ },
        )

        calls shouldBe 0
    }

    @Test
    fun `cancellation is not swallowed as a failed image`() = runTest {
        shouldThrow<CancellationException> {
            ImportCoverEnrichment.enrich(
                session = session(listOf(entry("1"))),
                fetchCover = { throw CancellationException("screen closed") },
                saveCover = { _, _, _ -> },
            )
        }
    }

    @Test
    fun `a MangaBaka session with a blank cover needs enrichment`() {
        ImportCoverEnrichment.hasMissingCovers(session(listOf(entry("1", coverUrl = " ")))).shouldBeTrue()
    }
}
