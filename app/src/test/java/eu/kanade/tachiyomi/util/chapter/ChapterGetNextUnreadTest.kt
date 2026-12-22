package eu.kanade.tachiyomi.util.chapter

import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.applyScanlatorVisibility
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar

// AK -->
/**
 * The continue pick under the "bookmarked only" filter, on the list applyScanlatorVisibility hands the library and
 * the details screen. GroupA has 5 and 6; GroupB split 5 into 5.1 (bookmarked, read) and 5.2 (unread), and its parts
 * win 5. The split chapter is bookmarked as a whole, so its unread part is what continue opens.
 */
class ChapterGetNextUnreadTest {

    private lateinit var previousInjekt: InjektScope

    // The downloaded filter reads the global "downloaded only" switch through Injekt
    @BeforeEach
    fun setUp() {
        val downloadedOnly = mockk<Preference<Boolean>> { every { get() } returns false }
        val basePreferences = mockk<BasePreferences> { every { downloadedOnly() } returns downloadedOnly }
        previousInjekt = Injekt
        Injekt = InjektScope(DefaultRegistrar()).apply { addSingleton(basePreferences) }
    }

    @AfterEach
    fun tearDown() {
        Injekt = previousInjekt
    }

    private val manga = Manga.create().copy(
        id = 1L,
        chapterFlags = Manga.CHAPTER_SHOW_BOOKMARKED or Manga.CHAPTER_SORTING_NUMBER or Manga.CHAPTER_SORT_ASC,
    )

    private fun chapter(id: Long, number: Double, scanlator: String, read: Boolean = false, bookmark: Boolean = false) =
        Chapter.create().copy(
            id = id,
            mangaId = 1L,
            chapterNumber = number,
            scanlator = scanlator,
            read = read,
            bookmark = bookmark,
        )

    private val visible = listOf(
        chapter(1, 5.0, "GroupA"),
        chapter(2, 5.1, "GroupB", read = true, bookmark = true),
        chapter(3, 5.2, "GroupB"),
        chapter(4, 6.0, "GroupA"),
    ).applyScanlatorVisibility(emptyList(), emptySet(), mergeEnabled = true, chapterFlags = manga.chapterFlags)

    @Test
    fun `the details screen continues with the split chapter's unbookmarked part`() {
        val items = visible.map {
            ChapterList.Item(
                chapter = it,
                downloadState = Download.State.NOT_DOWNLOADED,
                downloadProgress = 0,
                sourceName = null,
                showScanlator = true,
            )
        }

        items.getNextUnread(manga)?.id shouldBe 3L
    }

    @Test
    fun `the library continues with the split chapter's unbookmarked part`() {
        val downloadManager = mockk<DownloadManager> {
            every { isChapterDownloaded(any(), any(), any(), any(), any(), any()) } returns false
        }

        visible.getNextUnread(manga, downloadManager, emptyMap())?.id shouldBe 3L
    }
}
// AK <--
