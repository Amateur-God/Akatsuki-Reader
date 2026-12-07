package eu.kanade.tachiyomi.data.download

import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class DownloadSourceDirAssignmentTest {

    // The built-in Komga (id 6918) and a Komga extension served through it (the "delegated
    // sources" substitution keeps the extension's id) both stringify to "Komga (ALL)".
    private val builtInKomga = "Komga (ALL)" to 6918L
    private val delegatedKomgaExt = "Komga (ALL)" to 914_800_001L

    @Test
    fun `colliding source directory names keep every owning id`() {
        val map = DownloadSourceDirAssignment.sourceIdsByDirName(listOf(builtInKomga, delegatedKomgaExt))

        // Red/green for #126: the old single-valued `associate { name to id }` kept only one
        // of the two ids here, so the other id lost its downloads on every rescan.
        map["komga (all)"].orEmpty() shouldContainExactlyInAnyOrder listOf(6918L, 914_800_001L)
    }

    @Test
    fun `post-restart rescan assigns the shared on-disk directory to both ids`() {
        val sourceMap = DownloadSourceDirAssignment.sourceIdsByDirName(listOf(builtInKomga, delegatedKomgaExt))

        // What renewCache sees on disk after a restart: one "Komga (ALL)" directory.
        val assigned = DownloadSourceDirAssignment.assignDiskDirs(listOf("Komga (ALL)"), sourceMap)

        // The reconstruction must hand the directory to both owners — with the old lookup
        // exactly one (6918L, 914_800_001L) pair came out and the other id's chapters read
        // as not-downloaded while their files stayed in the folder.
        assigned shouldContainExactlyInAnyOrder listOf(
            6918L to "Komga (ALL)",
            914_800_001L to "Komga (ALL)",
        )
    }

    @Test
    fun `directory name matching is case-insensitive on both sides`() {
        val sourceMap = DownloadSourceDirAssignment.sourceIdsByDirName(listOf("Komga (ALL)" to 6918L))

        DownloadSourceDirAssignment.assignDiskDirs(listOf("KOMGA (all)"), sourceMap) shouldBe
            listOf(6918L to "KOMGA (all)")
    }

    @Test
    fun `directory no known source claims stays unassigned`() {
        val sourceMap = DownloadSourceDirAssignment.sourceIdsByDirName(listOf(builtInKomga))

        DownloadSourceDirAssignment.assignDiskDirs(listOf("Some Removed Source (EN)"), sourceMap) shouldBe emptyList()
    }

    @Test
    fun `blank directory names are ignored`() {
        val sourceMap = DownloadSourceDirAssignment.sourceIdsByDirName(listOf("" to 1L))

        DownloadSourceDirAssignment.assignDiskDirs(listOf("", " "), sourceMap) shouldBe emptyList()
    }

    @Test
    fun `distinct sources keep their own directories`() {
        val sourceMap = DownloadSourceDirAssignment.sourceIdsByDirName(
            listOf(
                "Komga (ALL)" to 6918L,
                "MangaDex (EN)" to 2L,
            ),
        )

        DownloadSourceDirAssignment.assignDiskDirs(listOf("Komga (ALL)", "MangaDex (EN)"), sourceMap) shouldBe
            listOf(6918L to "Komga (ALL)", 2L to "MangaDex (EN)")
    }

    @Test
    fun `shared directory plus independent sources reconstruct every claimed directory only`() {
        val sourceMap = DownloadSourceDirAssignment.sourceIdsByDirName(
            listOf(builtInKomga, delegatedKomgaExt, "MangaDex (EN)" to 2L),
        )

        val diskDirs = listOf("Komga (ALL)", "MangaDex (EN)", "Removed Source (EN)", "", " ")
        val assigned = DownloadSourceDirAssignment.assignDiskDirs(diskDirs, sourceMap)
        val bySource = assigned.toMap()

        bySource[builtInKomga.second] shouldBe "Komga (ALL)"
        bySource[delegatedKomgaExt.second] shouldBe "Komga (ALL)"
        bySource[2L] shouldBe "MangaDex (EN)"
        bySource.size shouldBe 3
        assigned.count { it.second == "Komga (ALL)" } shouldBe 2
        assigned.any { it.second == "Removed Source (EN)" } shouldBe false
        assigned.any { it.second.isBlank() } shouldBe false
    }

    @Test
    fun `source matching accepts source name case differences without dropping unrelated ids`() {
        val sourceMap = DownloadSourceDirAssignment.sourceIdsByDirName(
            listOf(
                "Komga (ALL)" to 1L,
                "KOMGA (all)" to 2L,
                "MangaDex (EN)" to 3L,
            ),
        )

        DownloadSourceDirAssignment.assignDiskDirs(listOf("komga (ALL)", "MangaDex (EN)"), sourceMap)
            .toMap() shouldBe mapOf(1L to "komga (ALL)", 2L to "komga (ALL)", 3L to "MangaDex (EN)")
    }

    @Test
    fun `reconstruction result is independent of disk and source encounter order for shared and distinct sources`() {
        val sources = listOf(builtInKomga, delegatedKomgaExt, "MangaDex (EN)" to 2L)
        val diskDirs = listOf("MangaDex (EN)", "Komga (ALL)", "Removed Source (EN)")
        val diskSpellings = mapOf(
            "Komga (ALL)" to "Komga (ALL)",
            "MangaDex (EN)" to "MangaDex (EN)",
        )

        val forward = DownloadSourceDirAssignment.assignDiskDirs(
            diskDirs,
            DownloadSourceDirAssignment.sourceIdsByDirName(sources),
        ).toMap()
        val reversed = DownloadSourceDirAssignment.assignDiskDirs(
            diskDirs.reversed(),
            DownloadSourceDirAssignment.sourceIdsByDirName(sources.reversed()),
        ).toMap()

        forward shouldBe reversed
        forward shouldBe mapOf(
            builtInKomga.second to diskSpellings.getValue("Komga (ALL)"),
            delegatedKomgaExt.second to diskSpellings.getValue("Komga (ALL)"),
            2L to diskSpellings.getValue("MangaDex (EN)"),
        )
    }

    @Test
    fun `same disk directory does not cause source ids to replace one another and ids are not shared accidentally`() {
        val sourceMap = DownloadSourceDirAssignment.sourceIdsByDirName(
            listOf(builtInKomga, delegatedKomgaExt, builtInKomga, delegatedKomgaExt),
        )

        val ids = sourceMap["komga (all)"].orEmpty()
        ids.toSet() shouldBe setOf(builtInKomga.second, delegatedKomgaExt.second)
        // `groupBy` accumulates ids for colliding names; it never lets `associate` replace an id.
        // Legitimate duplicates are harmless, and unrelated names cannot land in this bucket.
        ids.all { it == builtInKomga.second || it == delegatedKomgaExt.second } shouldBe true
    }

    @Test
    fun `blank source names are not needed to reconstruct real disk directories`() {
        val sourceMap = DownloadSourceDirAssignment.sourceIdsByDirName(
            listOf("" to 99L, " " to 98L, builtInKomga),
        )

        DownloadSourceDirAssignment.assignDiskDirs(listOf("Komga (ALL)"), sourceMap) shouldBe
            listOf(builtInKomga.second to "Komga (ALL)")
    }

    @Test
    fun `total chapter count counts shared physical chapters once and unrelated sources separately`() {
        val sharedChapter = DownloadSourceDirAssignment.ChapterLocation(
            sourceRoot = "komga-source-dir",
            mangaName = "Book",
            chapterName = "Chapter 1",
        )
        val sharedOtherChapter = sharedChapter.copy(chapterName = "Chapter 2")
        val independentSourceChapter = sharedChapter.copy(sourceRoot = "mangadex-source-dir")
        val independentMangaChapter = sharedChapter.copy(mangaName = "Other Book")

        DownloadSourceDirAssignment.totalChapterCount(
            listOf(
                sharedChapter,
                sharedChapter, // built-in Komga source id
                sharedChapter, // delegated Komga source id
                sharedOtherChapter,
                sharedOtherChapter,
                independentSourceChapter,
                independentMangaChapter,
            ),
        ) shouldBe 4
    }

    @Test
    fun `total chapter count preserves distinct chapters in distinct directories and manga`() {
        val base = DownloadSourceDirAssignment.ChapterLocation("root", "manga", "chapter")
        val locations = listOf(
            base,
            base.copy(sourceRoot = "root2"),
            base.copy(mangaName = "manga2"),
            base.copy(chapterName = "chapter2"),
            base.copy(sourceRoot = "root2", mangaName = "manga2", chapterName = "chapter2"),
        )

        // Every physical source/manga/chapter triple is different, so all five must be retained.
        locations.distinct().size shouldBe 5
        DownloadSourceDirAssignment.totalChapterCount(locations) shouldBe 5
    }
}
