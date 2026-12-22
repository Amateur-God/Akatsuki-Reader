package eu.kanade.tachiyomi.akatsuki.extension

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupMergedMangaReference
import eu.kanade.tachiyomi.extension.model.Extension
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import mihon.domain.extension.model.ExtensionStore
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/** Akatsuki: a restored backup's sources are traced to the extensions that provide them. */
@Execution(ExecutionMode.CONCURRENT)
class RestoredExtensionMatcherTest {

    private fun extension(
        pkgName: String,
        storeName: String,
        vararg sourceIds: Long,
        signature: String = "hash",
    ) = Extension.Available(
        name = pkgName.substringAfterLast('.'),
        pkgName = pkgName,
        versionName = "1.4.1",
        versionCode = 1,
        libVersion = 1.4,
        lang = "en",
        isNsfw = false,
        signatureHash = signature,
        storeName = storeName,
        sources = sourceIds.map { Extension.Available.Source(it, "en", "Source $it", "https://example.org") },
        apkUrl = "https://example.org/$pkgName.apk",
        iconUrl = "https://example.org/$pkgName.png",
        store = ExtensionStore(
            indexUrl = "https://example.org/$storeName/repo.json",
            name = storeName,
            badgeLabel = storeName,
            signingKey = "key",
            contact = ExtensionStore.Contact("https://example.org", null),
            isLegacy = false,
            extensionListUrl = null,
        ),
    )

    @Test
    fun `only sources the library uses count, with what merged entries are made of`() {
        val merged = BackupManga(
            source = 6969,
            url = "merged",
            mergedMangaReferences = listOf(
                BackupMergedMangaReference(mangaSourceId = 6969, mangaUrl = "merged"),
                BackupMergedMangaReference(mangaSourceId = 2, mangaUrl = "part"),
                BackupMergedMangaReference(mangaSourceId = 1, mangaUrl = "a"),
            ),
        )
        val entries = listOf(
            BackupManga(source = 1, url = "a"),
            BackupManga(source = 1, url = "b"),
            merged,
            BackupManga(source = 2, url = "part", favorite = false),
            BackupManga(source = 3, url = "migrated away", favorite = false),
        )

        RestoredExtensionMatcher.libraryEntriesPerSource(entries) shouldBe mapOf(1L to 2, 6969L to 1, 2L to 1)
    }

    @Test
    fun `a missing source is traced to its extension, counting its entries`() {
        val match = RestoredExtensionMatcher.match(
            entriesPerSource = mapOf(1L to 3, 2L to 2, 3L to 5),
            available = listOf(extension("ext.multi", "Store", 1, 2), extension("ext.single", "Store", 3)),
            installedSourceIds = emptySet(),
        )

        match.extensions.map { it.identityKey to it.entryCount } shouldContainExactly listOf(
            "ext.multi_hash" to 5,
            "ext.single_hash" to 5,
        )
        match.unmatchedSourceIds.shouldBeEmpty()
    }

    @Test
    fun `installed and ignored sources are left out`() {
        val match = RestoredExtensionMatcher.match(
            entriesPerSource = mapOf(1L to 1, 0L to 4, 9L to 2),
            available = listOf(extension("ext.one", "Store", 1)),
            installedSourceIds = setOf(1L),
            ignoredSourceIds = setOf(0L, 9L),
        )

        match.extensions.shouldBeEmpty()
        match.unmatchedSourceIds.shouldBeEmpty()
    }

    @Test
    fun `a source no store lists is reported`() {
        val match = RestoredExtensionMatcher.match(
            entriesPerSource = mapOf(1L to 1, 42L to 1),
            available = listOf(extension("ext.one", "Store", 1)),
            installedSourceIds = emptySet(),
        )

        match.extensions.map { it.identityKey } shouldContainExactly listOf("ext.one_hash")
        match.unmatchedSourceIds shouldBe setOf(42L)
    }

    @Test
    fun `a source two stores list is offered once, from the same store each time`() {
        val match = RestoredExtensionMatcher.match(
            entriesPerSource = mapOf(1L to 1),
            available = listOf(extension("ext.b", "Second", 1), extension("ext.a", "First", 1)),
            installedSourceIds = emptySet(),
        )

        match.extensions.map { it.identityKey to it.storeName } shouldContainExactly listOf("ext.a_hash" to "First")
    }

    @Test
    fun `one package signed by two stores is two extensions`() {
        val match = RestoredExtensionMatcher.match(
            entriesPerSource = mapOf(1L to 1, 2L to 1),
            available = listOf(
                extension("ext.a", "First", 1, signature = "one"),
                extension("ext.a", "Second", 2, signature = "two"),
            ),
            installedSourceIds = emptySet(),
        )

        match.extensions.map { it.identityKey to it.storeName } shouldContainExactly
            listOf("ext.a_one" to "First", "ext.a_two" to "Second")
        PendingExtensionInstalls(match.extensions).without(setOf("ext.a_one")).extensions
            .map { it.identityKey } shouldContainExactly listOf("ext.a_two")
    }

    @Test
    fun `what is left to install still knows it came from the old app`() {
        val pending = PendingExtensionInstalls(
            extensions = listOf(PendingExtension("ext.a_one", "A", "Store", 1), PendingExtension("ext.b_one", "B", "Store", 1)),
            fromOldApp = true,
        )

        pending.without(setOf("ext.a_one")).fromOldApp shouldBe true
        PendingExtensionInstalls().fromOldApp shouldBe false
    }
}
