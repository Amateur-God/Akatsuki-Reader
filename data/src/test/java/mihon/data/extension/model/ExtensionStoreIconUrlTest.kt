package mihon.data.extension.model

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class ExtensionStoreIconUrlTest {

    @Test
    fun `relative icon URLs resolve against the repo index`() {
        resolveExtensionStoreIconUrl("icon.png", "https://example.org/repo.json") shouldBe
            "https://example.org/icon.png"
        resolveExtensionStoreIconUrl("assets/icon.png", "https://example.org/repo.json") shouldBe
            "https://example.org/assets/icon.png"
        resolveExtensionStoreIconUrl("../icon.png", "https://example.org/repo.json") shouldBe
            "https://example.org/icon.png"
    }

    @Test
    fun `absolute http icon URLs are preserved`() {
        resolveExtensionStoreIconUrl("https://cdn.example.org/icon.png", "https://example.org/repo.json") shouldBe
            "https://cdn.example.org/icon.png"
    }

    @Test
    fun `missing blank or unusable icon URLs return null`() {
        resolveExtensionStoreIconUrl(null, "https://example.org/repo.json") shouldBe null
        resolveExtensionStoreIconUrl("", "https://example.org/repo.json") shouldBe null
        resolveExtensionStoreIconUrl("   ", "https://example.org/repo.json") shouldBe null
        resolveExtensionStoreIconUrl("icon.png", "not a url") shouldBe null
        resolveExtensionStoreIconUrl("javascript:alert(1)", "https://example.org/repo.json") shouldBe null
    }

    @Test
    fun `legacy repo reads icon from meta`() {
        val repo = NetworkLegacyExtensionRepo(
            indexV2 = null,
            meta = NetworkLegacyExtensionRepo.Meta(
                name = "Example",
                shortName = null,
                website = "https://example.org",
                signingKeyFingerprint = "signing-key",
                icon = "icon.png",
            ),
        )

        repo.toExtensionStore("https://example.org/repo.json").iconUrl shouldBe "https://example.org/icon.png"
    }

    @Test
    fun `legacy repo without icon keeps existing fallback`() {
        val repo = NetworkLegacyExtensionRepo(
            indexV2 = null,
            meta = NetworkLegacyExtensionRepo.Meta(
                name = "Example",
                shortName = null,
                website = "https://example.org",
                signingKeyFingerprint = "signing-key",
            ),
        )

        repo.toExtensionStore("https://example.org/repo.json").iconUrl shouldBe null
    }

    @Test
    fun `current repo propagates icon URL`() {
        val repo = NetworkExtensionStore(
            name = "Example",
            badgeLabel = "EX",
            signingKey = "signing-key",
            contact = NetworkExtensionStore.Contact(website = "https://example.org", discord = null),
            iconUrl = "https://example.org/icon.png",
            extensionList = null,
            extensionListUrl = null,
        )

        repo.toExtensionStore("https://example.org/repo.json").iconUrl shouldBe "https://example.org/icon.png"
    }
}
