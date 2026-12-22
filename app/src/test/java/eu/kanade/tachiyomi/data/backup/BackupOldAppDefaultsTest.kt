package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupMergedMangaReference
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import eu.kanade.tachiyomi.data.backup.models.IntPreferenceValue
import io.kotest.matchers.shouldBe
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * Akatsuki: the previous Akatsuki app gave every backup field a default and left a field out when it held it, so its
 * backups lack fields this app's models required (a track's libraryId 0, a chapter's empty name, local source id 0).
 * They decode with those defaults now, and this app keeps writing the fields, so Mihon and other forks still read its
 * backups.
 */
@Execution(ExecutionMode.CONCURRENT)
class BackupOldAppDefaultsTest {

    @Test
    fun `an old-app backup without default-valued fields decodes`() {
        val old = OldBackup(
            backupManga = listOf(
                OldManga(
                    chapters = listOf(OldChapter(url = "/c")),
                    tracking = listOf(OldTracking(syncId = 2)),
                    history = listOf(OldHistory(url = "/c")),
                    mergedMangaReferences = listOf(OldMergedReference(mangaUrl = "/m")),
                ),
            ),
            backupCategories = listOf(OldCategory(order = 1)),
            backupSources = listOf(OldSource(name = "Local")),
            backupExtensionStores = listOf(OldExtensionStore(indexUrl = "https://example.org/index.min.json")),
        )

        val backup = ProtoBuf.decodeFromByteArray(
            Backup.serializer(),
            ProtoBuf.encodeToByteArray(OldBackup.serializer(), old),
        )

        val manga = backup.backupManga.single()
        manga.source shouldBe 0L
        manga.url shouldBe ""
        manga.chapters.single().name shouldBe ""
        manga.tracking.single().libraryId shouldBe 0L
        manga.history.single().lastRead shouldBe 0L
        manga.mergedMangaReferences.single().mangaSourceId shouldBe 0L
        backup.backupCategories.single().name shouldBe ""
        backup.backupSources.single().sourceId shouldBe 0L
        backup.backupExtensionStores.single().signingKey shouldBe ""
    }

    @Test
    fun `this app still writes the fields at their defaults`() {
        // Decoding into models that require every field fails if one was left out
        val track = ProtoBuf.encodeToByteArray(BackupTracking.serializer(), BackupTracking(syncId = 0, libraryId = 0))
        val reference = ProtoBuf.encodeToByteArray(
            BackupMergedMangaReference.serializer(),
            BackupMergedMangaReference(),
        )
        val preference = ProtoBuf.encodeToByteArray(
            BackupPreference.serializer(),
            BackupPreference("key", IntPreferenceValue(0)),
        )

        ProtoBuf.decodeFromByteArray(RequiredTracking.serializer(), track).libraryId shouldBe 0L
        ProtoBuf.decodeFromByteArray(RequiredReference.serializer(), reference).mangaSourceId shouldBe 0L
        ProtoBuf.decodeFromByteArray(BackupPreference.serializer(), preference).value shouldBe IntPreferenceValue(0)
        ProtoBuf.decodeFromByteArray(RequiredPreference.serializer(), preference).value.value.value shouldBe 0
    }

    @Test
    fun `an old-app setting of 0 decodes`() {
        val bytes = ProtoBuf.encodeToByteArray(OldPreference.serializer(), OldPreference("key", OldIntWrapper(IntPreferenceValue.serializer().descriptor.serialName, OldIntValue())))

        ProtoBuf.decodeFromByteArray(BackupPreference.serializer(), bytes).value shouldBe IntPreferenceValue(0)
    }

    // Stock-shaped models that require every field, as Mihon's do

    @Serializable
    class RequiredTracking(@ProtoNumber(1) val syncId: Int, @ProtoNumber(2) val libraryId: Long)

    @Serializable
    class RequiredReference(
        @ProtoNumber(1) val isInfoManga: Boolean,
        @ProtoNumber(2) val getChapterUpdates: Boolean,
        @ProtoNumber(3) val chapterSortMode: Int,
        @ProtoNumber(4) val chapterPriority: Int,
        @ProtoNumber(5) val downloadChapters: Boolean,
        @ProtoNumber(6) val mergeUrl: String,
        @ProtoNumber(7) val mangaUrl: String,
        @ProtoNumber(8) val mangaSourceId: Long,
    )

    @Serializable
    class RequiredPreference(@ProtoNumber(1) val key: String, @ProtoNumber(2) val value: RequiredIntWrapper)

    /** How the polymorphic value is written: its class name, then the value message. */
    @Serializable
    class RequiredIntWrapper(@ProtoNumber(1) val type: String, @ProtoNumber(2) val value: RequiredInt)

    @Serializable
    class RequiredInt(@ProtoNumber(1) val value: Int)

    @Serializable
    class OldPreference(@ProtoNumber(1) val key: String = "", @ProtoNumber(2) val value: OldIntWrapper)

    /** The framework always writes the class name and the value message, here an empty one. */
    @Serializable
    class OldIntWrapper(@ProtoNumber(1) val type: String, @ProtoNumber(2) val value: OldIntValue)

    @Serializable
    class OldIntValue(@ProtoNumber(1) val value: Int = 0)

    // The old app's models as far as needed: every field defaulted, so the default ProtoBuf leaves it out

    @Serializable
    class OldBackup(
        @ProtoNumber(1) val backupManga: List<OldManga> = emptyList(),
        @ProtoNumber(2) val backupCategories: List<OldCategory> = emptyList(),
        @ProtoNumber(101) val backupSources: List<OldSource> = emptyList(),
        @ProtoNumber(106) val backupExtensionStores: List<OldExtensionStore> = emptyList(),
    )

    @Serializable
    class OldManga(
        @ProtoNumber(1) val source: Long = 0,
        @ProtoNumber(2) val url: String = "",
        @ProtoNumber(16) val chapters: List<OldChapter> = emptyList(),
        @ProtoNumber(18) val tracking: List<OldTracking> = emptyList(),
        @ProtoNumber(104) val history: List<OldHistory> = emptyList(),
        @ProtoNumber(600) val mergedMangaReferences: List<OldMergedReference> = emptyList(),
    )

    @Serializable
    class OldChapter(@ProtoNumber(1) val url: String = "", @ProtoNumber(2) val name: String = "")

    @Serializable
    class OldTracking(@ProtoNumber(1) val syncId: Int = 0, @ProtoNumber(2) val libraryId: Long = 0)

    @Serializable
    class OldHistory(@ProtoNumber(1) val url: String = "", @ProtoNumber(2) val lastRead: Long = 0)

    @Serializable
    class OldMergedReference(
        @ProtoNumber(1) val isInfoManga: Boolean = false,
        @ProtoNumber(7) val mangaUrl: String = "",
        @ProtoNumber(8) val mangaSourceId: Long = 0,
    )

    @Serializable
    class OldCategory(@ProtoNumber(1) val name: String = "", @ProtoNumber(2) val order: Long = 0)

    @Serializable
    class OldSource(@ProtoNumber(1) val name: String = "", @ProtoNumber(2) val sourceId: Long = 0)

    @Serializable
    class OldExtensionStore(
        @ProtoNumber(1) val indexUrl: String = "",
        @ProtoNumber(2) val name: String = "",
        @ProtoNumber(5) val signingKey: String = "",
    )
}
