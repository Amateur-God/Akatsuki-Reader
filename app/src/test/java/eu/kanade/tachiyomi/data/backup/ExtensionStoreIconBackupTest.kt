package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.backupExtensionStoreMapper
import eu.kanade.tachiyomi.data.backup.restore.restorers.ExtensionStoreRestorer
import eu.kanade.tachiyomi.data.sync.extensionStoresDiffer
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.protobuf.ProtoBuf
import mihon.domain.extension.model.ExtensionStore
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.data.Database

@Execution(ExecutionMode.CONCURRENT)
class ExtensionStoreIconBackupTest {

    @Test
    fun `extension store backup retains icon URL`() {
        val store = ExtensionStore(
            indexUrl = "https://example.org/repo.json",
            name = "Example",
            badgeLabel = "EX",
            signingKey = "signing-key",
            contact = ExtensionStore.Contact(website = "https://example.org", discord = null),
            isLegacy = true,
            extensionListUrl = null,
            iconUrl = "https://example.org/icon.png",
        )

        backupExtensionStoreMapper(store).iconUrl shouldBe "https://example.org/icon.png"
    }

    @Test
    fun `extension store restore passes icon URL to database`() {
        val database = mockk<Database>(relaxed = true)
        val backup = BackupExtensionStore(
            indexUrl = "https://example.org/repo.json",
            name = "Example",
            badgeLabel = "EX",
            signingKey = "signing-key",
            contactWebsite = "https://example.org",
            contactDiscord = null,
            isLegacy = true,
            extensionListUrl = null,
            iconUrl = "https://example.org/icon.png",
        )

        runTest {
            ExtensionStoreRestorer(database)(backup)
        }

        verify {
            database.extension_storeQueries.upsert(
                indexUrl = "https://example.org/repo.json",
                name = "Example",
                badgeLabel = "EX",
                signingKey = "signing-key",
                contactWebsite = "https://example.org",
                contactDiscord = null,
                isLegacy = true,
                extensionListUrl = null,
                iconUrl = "https://example.org/icon.png",
            )
        }
    }

    @Test
    fun `extension store backup protobuf retains icon URL`() {
        val backup = BackupExtensionStore(
            indexUrl = "https://example.org/repo.json",
            name = "Example",
            contactWebsite = "https://example.org",
            iconUrl = "https://example.org/icon.png",
        )

        val restored = ProtoBuf.Default.decodeFromByteArray(
            BackupExtensionStore.serializer(),
            ProtoBuf.Default.encodeToByteArray(BackupExtensionStore.serializer(), backup),
        )

        restored.iconUrl shouldBe "https://example.org/icon.png"
    }

    @Test
    fun `extension store icon change triggers sync`() {
        fun backup(iconUrl: String?) = BackupExtensionStore(
            indexUrl = "https://example.org/repo.json",
            name = "Example",
            contactWebsite = "https://example.org",
            iconUrl = iconUrl,
        )

        extensionStoresDiffer(listOf(backup(null)), listOf(backup("https://example.org/icon.png"))) shouldBe true
        extensionStoresDiffer(
            listOf(backup("https://example.org/icon.png")),
            listOf(backup("https://example.org/icon.png")),
        ) shouldBe false
    }

    @Test
    fun `extension store backup keeps missing icon URL`() {
        val store = ExtensionStore(
            indexUrl = "https://example.org/repo.json",
            name = "Example",
            badgeLabel = "EX",
            signingKey = "signing-key",
            contact = ExtensionStore.Contact(website = "https://example.org", discord = null),
            isLegacy = true,
            extensionListUrl = null,
        )

        backupExtensionStoreMapper(store).iconUrl shouldBe null
    }
}
