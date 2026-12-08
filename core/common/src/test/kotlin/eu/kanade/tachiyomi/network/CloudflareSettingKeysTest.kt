package eu.kanade.tachiyomi.network

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.core.common.preference.InMemoryPreferenceStore

@Execution(ExecutionMode.CONCURRENT)
class CloudflareSettingKeysTest {

    @Test
    fun `cloudflare solve popup key is stable and enabled by default`() {
        val key = CloudflareSettingKeys.SHOW_SOLVE_POPUP

        key.key shouldBe "show_cloudflare_solve_popup"
        key.default shouldBe true
        CloudflareSettingKeys.all.single() shouldBe key
    }

    @Test
    fun `users who have not chosen keep popups enabled`() {
        val preferences = NetworkPreferences(InMemoryPreferenceStore())

        preferences.showCloudflareSolvePopup.get() shouldBe true
        preferences.showCloudflareSolvePopup.isSet() shouldBe false
        preferences.showCloudflareSolvePopup.defaultValue() shouldBe true
    }

    @Test
    fun `an explicit off is honoured`() {
        val key = CloudflareSettingKeys.SHOW_SOLVE_POPUP
        val store = InMemoryPreferenceStore(
            initialPreferences = sequenceOf(
                InMemoryPreferenceStore.InMemoryPreference(
                    key = key.key,
                    data = false,
                    defaultValue = key.default,
                ),
            ),
        )
        val preferences = NetworkPreferences(store)

        preferences.showCloudflareSolvePopup.get() shouldBe false
        preferences.showCloudflareSolvePopup.isSet() shouldBe true
    }

    @Test
    fun `an explicit on is honoured`() {
        val key = CloudflareSettingKeys.SHOW_SOLVE_POPUP
        val store = InMemoryPreferenceStore(
            initialPreferences = sequenceOf(
                InMemoryPreferenceStore.InMemoryPreference(
                    key = key.key,
                    data = true,
                    defaultValue = key.default,
                ),
            ),
        )

        NetworkPreferences(store).showCloudflareSolvePopup.get() shouldBe true
    }
}
