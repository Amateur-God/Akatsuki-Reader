package eu.kanade.tachiyomi.akatsuki.backup

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BooleanPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringSetPreferenceValue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * Akatsuki: a backup from the previous Akatsuki app (built on Hyoukan) restores like one of this app's own. The
 * fixtures are written with the old app's field numbers ([OldBackup]) and read back through both of this app's models,
 * as BackupRestorer reads a backup file.
 */
@Execution(ExecutionMode.CONCURRENT)
class HyoukanBackupTransformerTest {

    private val extension = 100L
    private val serverCopy = HyoukanSourceIds.serverSourceId(extension.toString())

    private fun read(old: OldBackup): Pair<Backup, HyoukanBackup> {
        val bytes = ProtoBuf.encodeToByteArray(OldBackup.serializer(), old)
        return ProtoBuf.decodeFromByteArray(Backup.serializer(), bytes) to
            ProtoBuf.decodeFromByteArray(HyoukanBackup.serializer(), bytes)
    }

    private fun transform(old: OldBackup, knownSourceIds: List<Long> = emptyList()): HyoukanImport? {
        val (backup, legacy) = read(old)
        return HyoukanBackupTransformer(knownSourceIds).transform(backup, legacy)
    }

    @Test
    fun `a backup from another app passes through`() {
        val old = OldBackup(
            backupManga = listOf(OldManga(source = extension, url = "/a")),
            backupSources = listOf(OldSource("Extension", extension)),
        )

        transform(old).shouldBeNull()
    }

    @Test
    fun `another app's fields under the old app's numbers do not make it an old-app backup`() {
        // Suwayomi writes fields 601-603 on its categories, where the old app kept category sync data
        val old = OldBackup(
            backupManga = listOf(OldManga(source = extension, url = "/a", categories = listOf(0))),
            backupCategories = listOf(OldCategory("Reading", order = 0, id = 1, syncVersion = 3)),
            backupSources = listOf(OldSource("Extension", extension)),
        )

        transform(old).shouldBeNull()
    }

    @Test
    fun `an entry on the server copy moves back to the extension`() {
        val old = OldBackup(
            backupManga = listOf(
                OldManga(source = serverCopy, url = "/a", translateEnabled = false, upscaleEnabled = false),
            ),
            backupSources = listOf(OldSource("Extension (server)", serverCopy)),
        )

        // Only the installed extension knows the original id here
        val import = transform(old, knownSourceIds = listOf(extension)).shouldNotBeNull()

        import.backup.backupManga.single().source shouldBe extension
        import.backup.backupSources.map { it.sourceId } shouldContainExactly listOf(extension)
        import.report.remappedEntries shouldBe 1
    }

    @Test
    fun `an entry on the server copy is found without the network through the backup's own sources`() {
        val old = OldBackup(
            backupManga = listOf(OldManga(source = serverCopy, url = "/a")),
            backupSources = listOf(OldSource("Extension", extension), OldSource("Extension (server)", serverCopy)),
        )

        val import = transform(old).shouldNotBeNull()

        import.backup.backupManga.single().source shouldBe extension
        import.backup.backupSources.map { it.sourceId } shouldContainExactly listOf(extension)
    }

    @Test
    fun `the server copy and the original merge into one entry`() {
        val cover = byteArrayOf(1, 2, 3)
        val old = OldBackup(
            backupManga = listOf(
                OldManga(
                    source = extension,
                    url = "/a",
                    title = "Original",
                    dateAdded = 2_000,
                    version = 1,
                    chapters = listOf(OldChapter("/c1", "1"), OldChapter("/c2", "2", read = true)),
                    categories = listOf(0),
                    tracking = listOf(OldTracking(syncId = 1, libraryId = 7, lastChapterRead = 2f)),
                ),
                OldManga(
                    source = serverCopy,
                    url = "/a",
                    title = "Server copy",
                    dateAdded = 1_000,
                    version = 5,
                    chapters = listOf(OldChapter("/c1", "1", read = true, lastPageRead = 5)),
                    categoryIds = listOf(21),
                    tracking = listOf(OldTracking(syncId = 1, libraryId = 7, lastChapterRead = 5f, accountId = "x")),
                    customCover = cover,
                ),
            ),
            backupCategories = listOf(OldCategory("First", order = 0, id = 20), OldCategory("Second", order = 1, id = 21)),
            backupSources = listOf(OldSource("Extension", extension), OldSource("Extension (server)", serverCopy)),
        )

        val import = transform(old).shouldNotBeNull()

        val manga = import.backup.backupManga.single()
        manga.source shouldBe extension
        // The newer copy keeps its details
        manga.title shouldBe "Server copy"
        manga.dateAdded shouldBe 1_000
        manga.chapters.map { it.url } shouldContainExactlyInAnyOrder listOf("/c1", "/c2")
        manga.chapters.single { it.url == "/c1" }.read shouldBe true
        manga.chapters.single { it.url == "/c1" }.lastPageRead shouldBe 5
        manga.chapters.single { it.url == "/c2" }.read shouldBe true
        manga.categories shouldContainExactlyInAnyOrder listOf(0L, 1L)
        manga.tracking.single().lastChapterRead shouldBe 5f
        import.customCovers.getValue(extension to "/a")().use { it.readBytes() } shouldBe cover
        import.report.mergedEntries shouldBe 1
        import.report.dropped[HyoukanImportReport.Dropped.TRACKER_ACCOUNTS] shouldBe 1
    }

    @Test
    fun `a subcategory becomes a top-level Parent - Child category`() {
        val old = OldBackup(
            backupManga = listOf(
                // The old app numbers a subcategory's order within its parent: 0 is also Parent's order
                OldManga(source = extension, url = "/child", categories = listOf(0), categoryIds = listOf(11)),
                // Without category ids, orders name top-level categories
                OldManga(source = extension, url = "/other", categories = listOf(1)),
            ),
            backupCategories = listOf(
                OldCategory("Parent", order = 0, id = 10),
                OldCategory("Child", order = 0, id = 11, parentId = 10),
                OldCategory("Other", order = 1, id = 12),
            ),
        )

        val import = transform(old).shouldNotBeNull()

        import.backup.backupCategories.map { it.name } shouldContainExactly listOf("Parent", "Parent / Child", "Other")
        import.backup.backupCategories.map { it.order } shouldContainExactly listOf(0L, 1L, 2L)
        import.backup.backupManga.single { it.url == "/child" }.categories shouldContainExactly listOf(1L)
        import.backup.backupManga.single { it.url == "/other" }.categories shouldContainExactly listOf(2L)
        import.report.flattenedSubcategories shouldBe 1
    }

    @Test
    fun `settings only the old app used are dropped and source ids in settings move back`() {
        val (backup, legacy) = read(
            OldBackup(
                backupManga = listOf(OldManga(source = serverCopy, url = "/a")),
                backupSources = listOf(OldSource("Extension", extension)),
            ),
        )
        backup.backupPreferences = listOf(
            BackupPreference("pref_translate_info_1", StringPreferenceValue("x")),
            BackupPreference(HyoukanPreferenceKeys.oldAppOnly.first(), BooleanPreferenceValue(true)),
            BackupPreference("pinned_catalogues", StringSetPreferenceValue(setOf(serverCopy.toString(), "5"))),
            BackupPreference("migration_sources", StringPreferenceValue("$serverCopy,$extension,5")),
            BackupPreference("sources_tab_source_categories", StringSetPreferenceValue(setOf("$serverCopy|Fav"))),
            BackupPreference("pref_filter_library_tracked_1_v2", StringPreferenceValue("ENABLED_IS")),
        )

        val import = HyoukanBackupTransformer(emptyList()).transform(backup, legacy).shouldNotBeNull()

        val prefs = import.backup.backupPreferences.associate { it.key to it.value }
        prefs.keys shouldContainExactlyInAnyOrder listOf(
            "pinned_catalogues",
            "migration_sources",
            "sources_tab_source_categories",
            "pref_filter_library_tracked_1_v2",
        )
        prefs["pinned_catalogues"] shouldBe StringSetPreferenceValue(setOf(extension.toString(), "5"))
        prefs["migration_sources"] shouldBe StringPreferenceValue("$extension,5")
        prefs["sources_tab_source_categories"] shouldBe StringSetPreferenceValue(setOf("$extension|Fav"))
        prefs["pref_filter_library_tracked_1_v2"] shouldBe StringPreferenceValue("ENABLED_IS")
        import.report.droppedPreferences shouldBe 2
    }

    @Test
    fun `logins restore, stale plain copies and passwords bound to the device do not`() {
        HyoukanPreferenceKeys.isDropped("__PRIVATE_eh_igneous") shouldBe false
        HyoukanPreferenceKeys.isDropped("__PRIVATE_track_token_2") shouldBe false
        HyoukanPreferenceKeys.isDropped("eh_igneous") shouldBe true
        HyoukanPreferenceKeys.isDropped("__PRIVATE_sql_password") shouldBe true
        HyoukanPreferenceKeys.isDropped("sql_password") shouldBe true
    }

    @Test
    fun `the first sync after the import reads the server's copy`() {
        HyoukanPreferenceKeys.isDropped("sync_etag") shouldBe true
        HyoukanPreferenceKeys.isDropped("sync_service") shouldBe false
    }

    @Test
    fun `a source setting stored with another type than this app reads is left as it is`() {
        // pinned_catalogues is a string set here. A value of another type is not changed; the stock restore skips a
        // value whose type differs from the one stored on the device.
        val mismatched = BackupPreference("pinned_catalogues", StringPreferenceValue(serverCopy.toString()))

        mismatched.withSourcesMoved(mapOf(serverCopy to extension)) shouldBe mismatched
    }

    @Test
    fun `source settings follow the move, the extension's own settings win`() {
        val (backup, legacy) = read(
            OldBackup(
                backupManga = listOf(OldManga(source = serverCopy, url = "/a")),
                backupSources = listOf(OldSource("Extension", extension)),
            ),
        )
        backup.backupSourcePreferences = listOf(
            eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences(
                "source_$serverCopy",
                listOf(BackupPreference("quality", StringPreferenceValue("server"))),
            ),
            eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences(
                "source_$extension",
                listOf(BackupPreference("quality", StringPreferenceValue("own"))),
            ),
        )

        val import = HyoukanBackupTransformer(emptyList()).transform(backup, legacy).shouldNotBeNull()

        val sourcePrefs = import.backup.backupSourcePreferences.single()
        sourcePrefs.sourceKey shouldBe "source_$extension"
        sourcePrefs.prefs.single().value shouldBe StringPreferenceValue("own")
    }

    @Test
    fun `entries on old-app sources without an equivalent are reported as stubs`() {
        val old = OldBackup(
            backupManga = listOf(
                OldManga(source = HyoukanSourceIds.SERVER_LIBRARY, url = "/s", title = "On the server", translateEnabled = false),
                OldManga(source = HyoukanSourceIds.BUILT_IN_KOMGA, url = "/k", title = "On Komga", translateEnabled = false),
            ),
        )

        val import = transform(old).shouldNotBeNull()

        import.report.stubbed.map { it.title to it.kind } shouldContainExactlyInAnyOrder listOf(
            "On the server" to HyoukanImportReport.StubKind.SERVER_LIBRARY,
            "On Komga" to HyoukanImportReport.StubKind.BUILT_IN_KOMGA,
        )
    }

    @Test
    fun `this app's own backup with such stubs is not taken for the old app's`() {
        val own = OldBackup(listOf(OldManga(source = HyoukanSourceIds.BUILT_IN_KOMGA, url = "/k")))

        transform(own).shouldBeNull()
    }

    @Test
    fun `a cover on the old server gives way to the other copy's, or is fetched again`() {
        val onServer = "http://192.168.1.2:4567/api/v1/manga/12/thumbnail?x=1"
        val old = OldBackup(
            backupManga = listOf(
                OldManga(source = serverCopy, url = "/both", version = 2, thumbnailUrl = onServer),
                OldManga(source = extension, url = "/both", version = 1, thumbnailUrl = "https://site/both.jpg"),
                OldManga(source = serverCopy, url = "/blank", version = 2, thumbnailUrl = ""),
                OldManga(source = extension, url = "/blank", version = 1, thumbnailUrl = "https://site/blank.jpg"),
                OldManga(source = serverCopy, url = "/server", thumbnailUrl = onServer),
                OldManga(source = serverCopy, url = "/none", thumbnailUrl = ""),
                OldManga(source = serverCopy, url = "/site", thumbnailUrl = "https://site/a.jpg"),
                OldManga(source = extension, url = "/own", thumbnailUrl = onServer),
            ),
        )

        val import = transform(old).shouldNotBeNull()

        import.backup.backupManga.associate { it.url to it.thumbnailUrl } shouldBe mapOf(
            "/both" to "https://site/both.jpg",
            "/blank" to "https://site/blank.jpg",
            "/server" to null,
            "/none" to null,
            "/site" to "https://site/a.jpg",
            // An extension for the user's own server: that cover is its own
            "/own" to onServer,
        )
        import.report.coversToFetch shouldBe 2
    }

    // The old app's backup, with its field numbers, as far as these tests need it

    @Serializable
    class OldBackup(
        @ProtoNumber(1) val backupManga: List<OldManga>,
        @ProtoNumber(2) val backupCategories: List<OldCategory> = emptyList(),
        @ProtoNumber(101) val backupSources: List<OldSource> = emptyList(),
    )

    @Serializable
    class OldManga(
        @ProtoNumber(1) val source: Long,
        @ProtoNumber(2) val url: String,
        @ProtoNumber(3) val title: String = "Title",
        @ProtoNumber(9) val thumbnailUrl: String? = null,
        @ProtoNumber(13) val dateAdded: Long = 0,
        @ProtoNumber(16) val chapters: List<OldChapter> = emptyList(),
        @ProtoNumber(17) val categories: List<Long> = emptyList(),
        @ProtoNumber(18) val tracking: List<OldTracking> = emptyList(),
        @ProtoNumber(100) val favorite: Boolean = true,
        @ProtoNumber(109) val version: Long = 0,
        @ProtoNumber(613) val categoryIds: List<Long> = emptyList(),
        @ProtoNumber(618) val customCover: ByteArray? = null,
        // The old app writes both on every entry; null leaves them out, as another app's backup does
        @ProtoNumber(619) val translateEnabled: Boolean? = null,
        @ProtoNumber(620) val upscaleEnabled: Boolean? = null,
    )

    @Serializable
    class OldChapter(
        @ProtoNumber(1) val url: String,
        @ProtoNumber(2) val name: String,
        @ProtoNumber(4) val read: Boolean = false,
        @ProtoNumber(6) val lastPageRead: Long = 0,
    )

    @Serializable
    class OldTracking(
        @ProtoNumber(1) val syncId: Int,
        @ProtoNumber(2) val libraryId: Long,
        @ProtoNumber(6) val lastChapterRead: Float = 0f,
        @ProtoNumber(103) val accountId: String = "",
    )

    @Serializable
    class OldCategory(
        @ProtoNumber(1) val name: String,
        @ProtoNumber(2) val order: Long,
        @ProtoNumber(3) val id: Long,
        @ProtoNumber(901) val parentId: Long = 0,
        @ProtoNumber(601) val syncVersion: Long = 0,
    )

    @Serializable
    class OldSource(
        @ProtoNumber(1) val name: String,
        @ProtoNumber(2) val sourceId: Long,
    )
}
