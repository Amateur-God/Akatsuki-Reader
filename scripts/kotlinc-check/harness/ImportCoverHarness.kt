// Offline behavioral checks for MangaBaka site-export cover enrichment.
import eu.kanade.tachiyomi.data.track.core.TrackerId
import kotlinx.coroutines.runBlocking
import mihon.feature.libraryimport.domain.ImportCoverEnrichment
import tachiyomi.domain.importer.model.ImportEntry
import tachiyomi.domain.importer.model.ImportSession
import tachiyomi.domain.importer.model.ImportTrackingLink

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
}

private fun entry(id: String, cover: String? = null, linked: Boolean = true) = ImportEntry(
    id = id,
    title = "Entry $id",
    coverUrl = cover,
    trackingLinks = if (linked) {
        listOf(ImportTrackingLink(trackerId = TrackerId.MANGABAKA, remoteId = id.toLong()))
    } else {
        emptyList()
    },
)

fun main() = runBlocking {
    val session = ImportSession(
        id = "s",
        name = "mangabaka.json",
        sourceId = "mangabaka",
        createdAt = 1L,
        entries = listOf(entry("1", cover = "https://cdn/one.jpg"), entry("2"), entry("3", linked = false), entry("4")),
    )
    check("site export needs covers", ImportCoverEnrichment.hasMissingCovers(session), true)

    val fetched = mutableListOf<Long>()
    val saved = mutableListOf<Triple<String, String, String>>()
    val errors = mutableListOf<Long>()
    ImportCoverEnrichment.enrich(
        session = session,
        fetchCover = { id ->
            fetched += id
            if (id == 2L) throw java.io.IOException("offline")
            "https://cdn/$id.jpg"
        },
        saveCover = { sessionId, entryId, url -> saved += Triple(sessionId, entryId, url) },
        onError = { id, _ -> errors += id },
    )

    check("existing covers are not fetched", fetched.contains(1L), false)
    check("unlinked shells are not fetched", fetched.contains(3L), false)
    check("failure is reported", errors, listOf(2L))
    check("later covers still persist", saved, listOf(Triple("s", "4", "https://cdn/4.jpg")))

    val other = session.copy(sourceId = "other")
    check("other adapters do no MangaBaka lookups", ImportCoverEnrichment.hasMissingCovers(other), false)
    val complete = session.copy(entries = listOf(entry("1", cover = "https://cdn/one.jpg")))
    check("covered sessions do no lookups", ImportCoverEnrichment.hasMissingCovers(complete), false)

    println(if (failures == 0) "\nALL PASS" else "\n$failures FAILURES")
    if (failures > 0) kotlin.system.exitProcess(1)
    Unit
}
