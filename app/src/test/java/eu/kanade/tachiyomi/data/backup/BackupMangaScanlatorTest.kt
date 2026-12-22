package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.matchers.shouldBe
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.domain.manga.model.ScanlatorSettingsLimits

/**
 * Akatsuki: the smart scanlator merge settings travel in backups (and so in sync) as BackupManga fields 614-616,
 * the numbers Hyoukan used.
 */
@Execution(ExecutionMode.CONCURRENT)
class BackupMangaScanlatorTest {

    // Not a favorite: building a favorite Manga looks up its custom info through Injekt
    private fun backupManga(
        scanlatorPriority: List<String> = emptyList(),
        blacklistedChapters: List<String> = emptyList(),
        scanlatorRangeRules: List<String> = emptyList(),
    ) = BackupManga(
        source = 1L,
        url = "/manga/1",
        title = "Moriarty",
        favorite = false,
        scanlatorPriority = scanlatorPriority,
        blacklistedChapters = blacklistedChapters,
        scanlatorRangeRules = scanlatorRangeRules,
    )

    @Test
    fun `scanlator settings survive a backup round trip`() {
        val original = backupManga(
            scanlatorPriority = listOf("Scans", "Group A, Group B"),
            blacklistedChapters = listOf("1.0@Bad", "2.0@Worse#/chapter/2"),
            scanlatorRangeRules = listOf("1.0:5.0:Good"),
        )

        val bytes = ProtoBuf.encodeToByteArray(BackupManga.serializer(), original)
        val restored = ProtoBuf.decodeFromByteArray(BackupManga.serializer(), bytes).getMangaImpl()

        restored.scanlatorPriority shouldBe listOf("Scans", "Group A, Group B")
        restored.blacklistedChapters shouldBe listOf("1.0@Bad", "2.0@Worse#/chapter/2")
        restored.scanlatorRangeRules shouldBe listOf("1.0:5.0:Good")
    }

    @Test
    fun `a backup without these fields restores them as empty`() {
        val restored = backupManga().getMangaImpl()

        restored.scanlatorPriority shouldBe emptyList()
        restored.blacklistedChapters shouldBe emptyList()
        restored.scanlatorRangeRules shouldBe emptyList()
    }

    @Test
    fun `a backup's oversized scanlator settings are limited when restored`() {
        val restored = backupManga(
            scanlatorPriority = List(ScanlatorSettingsLimits.MAX_PRIORITY_ENTRIES + 1) { "Group $it" },
            blacklistedChapters = listOf("1.0@Bad", "", "1.0@Bad"),
            scanlatorRangeRules = listOf("x".repeat(ScanlatorSettingsLimits.MAX_ENTRY_LENGTH + 1), "1.0:5.0:Good"),
        ).getMangaImpl()

        restored.scanlatorPriority.size shouldBe ScanlatorSettingsLimits.MAX_PRIORITY_ENTRIES
        restored.blacklistedChapters shouldBe listOf("1.0@Bad")
        restored.scanlatorRangeRules shouldBe listOf("1.0:5.0:Good")
    }

    /** The shape of a Hyoukan backup's manga, cut down to the fields this test needs. */
    @Serializable
    private class HyoukanManga(
        @ProtoNumber(1) val source: Long,
        @ProtoNumber(2) val url: String,
        @ProtoNumber(3) val title: String,
        @ProtoNumber(100) val favorite: Boolean,
        @ProtoNumber(614) val scanlatorPriority: List<String>,
        @ProtoNumber(615) val blacklistedChapters: List<String>,
        @ProtoNumber(616) val scanlatorRangeRules: List<String>,
    )

    @Test
    fun `a Hyoukan backup's scanlator settings are read from fields 614 to 616`() {
        val hyoukan = HyoukanManga(
            source = 1L,
            url = "/manga/1",
            title = "Moriarty",
            favorite = false,
            scanlatorPriority = listOf("Scans"),
            blacklistedChapters = listOf("3.0@Bad"),
            scanlatorRangeRules = listOf("1.0:2.0:Scans"),
        )

        val bytes = ProtoBuf.encodeToByteArray(HyoukanManga.serializer(), hyoukan)
        val restored = ProtoBuf.decodeFromByteArray(BackupManga.serializer(), bytes)

        restored.scanlatorPriority shouldBe listOf("Scans")
        restored.blacklistedChapters shouldBe listOf("3.0@Bad")
        restored.scanlatorRangeRules shouldBe listOf("1.0:2.0:Scans")
    }
}
