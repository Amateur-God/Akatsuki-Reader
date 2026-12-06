package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.matchers.shouldBe
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class BackupMangaFeatureFlagsTest {

    @Test
    fun `per-manga feature flags survive protobuf serialization`() {
        val original = BackupManga(
            source = 1L,
            url = "/manga/1",
            translateEnabled = true,
            upscaleEnabled = false,
        )

        val restored = ProtoBuf.decodeFromByteArray<BackupManga>(ProtoBuf.encodeToByteArray(original))

        restored.translateEnabled shouldBe true
        restored.upscaleEnabled shouldBe false
    }

    @Test
    fun `absent feature flags remain distinguishable from false`() {
        val original = BackupManga(source = 1L, url = "/manga/legacy")

        val restored = ProtoBuf.decodeFromByteArray<BackupManga>(ProtoBuf.encodeToByteArray(original))

        restored.translateEnabled shouldBe null
        restored.upscaleEnabled shouldBe null
    }
}
