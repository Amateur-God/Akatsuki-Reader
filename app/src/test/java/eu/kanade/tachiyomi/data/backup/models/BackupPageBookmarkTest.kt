package eu.kanade.tachiyomi.data.backup.models

import io.kotest.matchers.shouldBe
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
@OptIn(ExperimentalSerializationApi::class)
class BackupPageBookmarkTest {

    @Test
    fun `protobuf round trip preserves chapter URL and zero-based source page`() {
        val original = BackupPageBookmark(chapterUrl = "chapter/12", pageIndex = 4)
        val encoded = ProtoBuf.encodeToByteArray(BackupPageBookmark.serializer(), original)
        val restored = ProtoBuf.decodeFromByteArray(BackupPageBookmark.serializer(), encoded)

        restored.chapterUrl shouldBe original.chapterUrl
        restored.pageIndex shouldBe original.pageIndex
    }

    @Test
    fun `category exclusion rides the additive backup field`() {
        val backup = backupCategoryMapper(
            tachiyomi.domain.category.model.Category(
                id = 2,
                name = "Subcategory",
                order = 0,
                flags = 0,
                hidden = false,
                parentId = 1,
                excludeFromAll = true,
            ),
        )

        backup.excludeFromAll shouldBe true
        backup.toCategory(id = 2).excludeFromAll shouldBe true
    }
}
