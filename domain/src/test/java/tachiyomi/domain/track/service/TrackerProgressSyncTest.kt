package tachiyomi.domain.track.service

import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.domain.track.model.Track

@Execution(ExecutionMode.CONCURRENT)
class TrackerProgressSyncTest {

    private fun track(
        id: Long,
        trackerId: Long,
        accountId: String = "",
        lastChapterRead: Double = 0.0,
    ) = Track(
        id = id,
        mangaId = 1L,
        trackerId = trackerId,
        accountId = accountId,
        remoteId = 100L + id,
        libraryId = null,
        title = "Vagabond",
        lastChapterRead = lastChapterRead,
        totalChapters = 327L,
        status = 1L,
        score = 0.0,
        remoteUrl = "https://example.com/$id",
        startDate = 0L,
        finishDate = 0L,
        private = false,
    )

    @Test
    fun `mismatchedKeys distinguishes accounts on the same tracker`() {
        val tracks = listOf(
            track(id = 1L, trackerId = 2L, accountId = "612045", lastChapterRead = 142.0),
            track(id = 2L, trackerId = 2L, accountId = "984310", lastChapterRead = 138.0),
            track(id = 3L, trackerId = 1L, accountId = "", lastChapterRead = 142.0),
        )

        TrackerProgressSync.mismatchedKeys(tracks) shouldContainExactlyInAnyOrder listOf(
            2L to "984310",
        )
    }

    @Test
    fun `resolvePreferredTrack picks matching preferredAccountId when present`() {
        val main = track(id = 1L, trackerId = 2L, accountId = "612045", lastChapterRead = 142.0)
        val alt = track(id = 2L, trackerId = 2L, accountId = "984310", lastChapterRead = 138.0)

        TrackerProgressSync.resolvePreferredTrack(
            tracks = listOf(alt, main),
            preferredTrackerId = 2L,
            preferredAccountId = "612045",
        ) shouldBe main
    }

    @Test
    fun `shouldHighlightMismatch evaluates preferred account instead of first row`() {
        val main = track(id = 1L, trackerId = 2L, accountId = "612045", lastChapterRead = 142.0)
        val alt = track(id = 2L, trackerId = 2L, accountId = "984310", lastChapterRead = 138.0)

        TrackerProgressSync.shouldHighlightMismatch(
            tracks = listOf(alt, main),
            preferredId = 2L,
            preferredAccountId = "612045",
        ) shouldBe false

        TrackerProgressSync.shouldHighlightMismatch(
            tracks = listOf(main, alt),
            preferredId = 2L,
            preferredAccountId = "984310",
        ) shouldBe true
    }

    @Test
    fun `shouldHighlightMismatch stays false when preferred tracker is not bound`() {
        val mal = track(id = 3L, trackerId = 1L, accountId = "", lastChapterRead = 10.0)
        val mu = track(id = 4L, trackerId = 7L, accountId = "", lastChapterRead = 14.0)

        TrackerProgressSync.shouldHighlightMismatch(
            tracks = listOf(mal, mu),
            preferredId = 2L,
            preferredAccountId = "612045",
        ) shouldBe false
    }
}
