package eu.kanade.tachiyomi.akatsuki.upgrade

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanBackupTransformer
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanImportReport.Dropped
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanSourceIds
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Akatsuki: the previous app's database, with that app's own table definitions, reads as the backup it would write. */
class LegacyDatabaseReaderTest {

    @TempDir
    lateinit var folder: File

    private lateinit var db: SQLiteConnection

    private val extension = 100L
    private val serverCopy = HyoukanSourceIds.serverSourceId(extension.toString())

    @BeforeEach
    fun setUp() {
        db = BundledSQLiteDriver().open(":memory:")
        javaClass.getResource("/akatsuki/legacy_schema_75.sql")!!.readText()
            .lineSequence().filterNot { it.startsWith("--") }.joinToString("\n")
            .split(";").map { it.trim() }.filter { it.isNotEmpty() }
            .forEach { db.execSQL(it) }
    }

    @AfterEach
    fun tearDown() = db.close()

    private fun manga(id: Long, source: Long, url: String, favoriteAt: Long?, extra: Map<String, String> = emptyMap()) {
        val columns = linkedMapOf(
            "id" to "$id", "source_id" to "$source", "remote_url" to "'$url'", "remote_title" to "'Title $id'",
            "remote_status" to "1", "remote_update_strategy" to "0", "user_favorite_at" to "$favoriteAt",
            "user_reader_flags" to "0", "user_chapter_flags" to "0", "state_cover_last_modified" to "0",
            "state_initialized" to "1",
        ) + extra
        db.execSQL("INSERT INTO manga(${columns.keys.joinToString()}) VALUES (${columns.values.joinToString()})")
    }

    private fun chapter(id: Long, mangaId: Long, url: String, read: Int = 0, page: Int = 0) = db.execSQL(
        """
        INSERT INTO chapter(id, manga_id, remote_url, remote_name, remote_scanlator, remote_chapter_number,
            remote_date_upload, remote_order, user_read, user_bookmark, user_bookmark_color, user_last_page_read,
            state_date_fetch, last_modified_at, version)
        VALUES ($id, $mangaId, '$url', 'Chapter $id', 'Group', 1.5, 10, $id, $read, 1, 3, $page, 20, 30, 4)
        """,
    )

    @Test
    fun `an entry reads with everything on it`() {
        manga(
            id = 7,
            source = extension,
            url = "/a",
            favoriteAt = 1_000,
            extra = mapOf(
                "remote_genre" to "'Action, Drama'",
                "user_notes" to "'a note'",
                "state_chapter_fetch_interval" to "-14",
                "version" to "9",
                "favorite_modified_at" to "5",
                "scanlator_priority" to "'Group, Other'",
                "blacklisted_chapters" to "'[\"1.0@Bad, Worse\"]'",
                "reread_count" to "2",
            ),
        )
        chapter(id = 1, mangaId = 7, url = "/a/1", read = 1, page = 3)
        db.execSQL("INSERT INTO history(id, manga_id, chapter_id, read_at, read_duration) VALUES (1, 7, 1, 111, 222)")
        db.execSQL("INSERT INTO excluded_scanlator VALUES (7, 'Hidden')")
        db.execSQL("INSERT INTO custom_manga_info(manga_id, title, genre, status) VALUES (7, 'Mine', 'X, Y', 2)")
        db.execSQL("INSERT INTO page_bookmark VALUES (7, 1, 4)")
        db.execSQL("INSERT INTO search_metadata VALUES (7, 'up', '{}', NULL, 1)")
        db.execSQL("INSERT INTO search_tags VALUES (1, 7, 'ns', 'tag', 0)")
        listOf("" to 3.0, "42" to 8.5).forEachIndexed { index, (account, chapter) ->
            db.execSQL(
                """
                INSERT INTO manga_track(id, manga_id, tracker_id, account_id, remote_id, remote_url, library_id, title,
                    last_chapter_read, total_chapters, status, score, start_date, finish_date)
                VALUES ($index, 7, 2, '$account', 77, 'https://t', NULL, 'T', $chapter, 10, 1, 7.5, 1, 2)
                """,
            )
        }
        val cover = File(folder, "cover").apply { writeText("cover") }

        val library = LegacyDatabaseReader(db) { id -> cover.takeIf { id == 7L } }.read()

        val manga = library.backup.backupManga.single()
        manga.favorite shouldBe true
        manga.dateAdded shouldBe 1_000
        manga.genre shouldContainExactly listOf("Action", "Drama")
        manga.notes shouldBe "a note"
        manga.fetchInterval shouldBe -14
        manga.version shouldBe 9
        manga.scanlatorPriority shouldContainExactly listOf("Group", "Other")
        manga.blacklistedChapters shouldContainExactly listOf("1.0@Bad, Worse")
        manga.excludedScanlators shouldContainExactly listOf("Hidden")
        manga.customTitle shouldBe "Mine"
        manga.customGenre shouldBe listOf("X", "Y")
        manga.customStatus shouldBe 2
        manga.memo.decodeToString() shouldBe "{}"
        manga.flatMetadata.shouldNotBeNull().searchTags.single().name shouldBe "tag"
        with(manga.chapters.single()) {
            url shouldBe "/a/1"
            read shouldBe true
            bookmark shouldBe true
            lastPageRead shouldBe 3
            chapterNumber shouldBe 1.5f
            version shouldBe 4
        }
        with(manga.history.single()) {
            url shouldBe "/a/1"
            lastRead shouldBe 111
            readDuration shouldBe 222
        }
        manga.tracking.map { it.mediaId } shouldContainExactly listOf(77L, 77L)

        val import = HyoukanBackupTransformer(library.knownSourceIds).convert(library.backup, library.extras)

        // Two accounts of one tracker are one track here: the one further along
        import.backup.backupManga.single().tracking.single().lastChapterRead shouldBe 8.5f
        import.customCovers.getValue(extension to "/a")().use { it.readBytes() }.decodeToString() shouldBe "cover"
        import.report.dropped[Dropped.REREAD] shouldBe 1
        import.report.dropped[Dropped.PAGE_BOOKMARKS] shouldBe 1
        import.report.dropped[Dropped.BOOKMARK_COLORS] shouldBe 1
    }

    @Test
    fun `the library, read entries and merged entries are kept, the rest is not`() {
        manga(1, extension, "/library", favoriteAt = 1)
        manga(2, extension, "/read", favoriteAt = null)
        chapter(1, 2, "/read/1", read = 1)
        manga(3, extension, "/browsed", favoriteAt = null)
        chapter(2, 3, "/browsed/1")
        manga(4, extension, "/merge", favoriteAt = null)
        manga(5, serverCopy, "/child", favoriteAt = null)
        db.execSQL("INSERT INTO merged VALUES (1, 1, 1, 0, 0, 1, 4, '/merge', 5, '/child', $serverCopy)")

        val library = LegacyDatabaseReader(db).read()

        library.backup.backupManga.map { it.url } shouldContainExactlyInAnyOrder
            listOf("/library", "/read", "/merge", "/child")
        library.backup.backupManga.single { it.url == "/merge" }.mergedMangaReferences.single().mangaUrl shouldBe "/child"

        val import = HyoukanBackupTransformer(library.knownSourceIds).convert(library.backup, library.extras)
        import.backup.backupManga.single { it.url == "/child" }.source shouldBe extension
        import.backup.backupManga.single { it.url == "/merge" }.mergedMangaReferences.single()
            .mangaSourceId shouldBe extension
    }

    @Test
    fun `categories, searches, feeds, stores and source names are read`() {
        manga(1, serverCopy, "/a", favoriteAt = 1)
        db.execSQL("INSERT INTO source VALUES ($extension, 'Real', 'en')")
        db.execSQL("INSERT INTO source VALUES ($serverCopy, 'Copy', 'en')")
        listOf("0, '', 0, 0", "10, 'Parent', 0, 0", "11, 'Child', 0, 10").forEach {
            db.execSQL("INSERT INTO category(id, name, `order`, parent_id, flags, manga_order) VALUES ($it, 0, '')")
        }
        db.execSQL("INSERT INTO manga_category VALUES (1, 11)")
        db.execSQL("INSERT INTO saved_search VALUES (1, $serverCopy, 'Search', NULL, NULL)")
        db.execSQL("INSERT INTO feed_saved_search VALUES (1, $serverCopy, 1, 1, 0)")
        db.execSQL("INSERT INTO feed_saved_search VALUES (2, $extension, NULL, 0, 1)")
        db.execSQL("INSERT INTO extension_store VALUES ('https://s', 'S', 'S', 'key', 'https://w', NULL, 0, NULL, NULL)")
        db.execSQL("INSERT INTO series_group(id, name) VALUES (1, 'Group')")

        val library = LegacyDatabaseReader(db).read()
        // Only the database knows the original id here: no extension, no network
        val import = HyoukanBackupTransformer(library.knownSourceIds).convert(library.backup, library.extras)

        import.backup.backupCategories.map { it.name } shouldContainExactly listOf("Parent", "Parent / Child")
        import.backup.backupManga.single().categories shouldContainExactly listOf(1L)
        import.backup.backupManga.single().source shouldBe extension
        import.backup.backupSources.single().sourceId shouldBe extension
        with(import.backup.backupSavedSearches.single()) {
            source shouldBe extension
            filterList shouldBe "[]"
        }
        import.backup.backupFeeds.map { it.source to it.savedSearch?.name } shouldContainExactly
            listOf(extension to "Search", extension to null)
        import.backup.backupExtensionStores.single().signingKey shouldBe "key"
        import.report.dropped[Dropped.SERIES_GROUPS] shouldBe 1
    }

    @Test
    fun `an earlier release's database without the later tables and columns reads too`() {
        db.execSQL("DROP TABLE series_group_member")
        db.execSQL("DROP TABLE series_group")
        db.execSQL("DROP TABLE page_bookmark")
        db.execSQL("ALTER TABLE category DROP COLUMN exclude_from_all")
        manga(1, extension, "/a", favoriteAt = 1)
        db.execSQL("INSERT INTO category(id, name, `order`, flags, manga_order) VALUES (1, 'C', 0, 0, '')")

        val library = LegacyDatabaseReader(db).read()

        library.backup.backupManga.single().url shouldBe "/a"
        library.extras.backupCategories.single().excludeFromAll shouldBe false
        library.extras.backupSeriesGroups.shouldBeEmpty()
    }

    @Test
    fun `another app's database is refused`() {
        val other = BundledSQLiteDriver().open(":memory:")
        other.execSQL("CREATE TABLE mangas(_id INTEGER)")

        shouldThrow<IllegalStateException> { LegacyDatabaseReader(other).read() }
        other.close()
    }
}
