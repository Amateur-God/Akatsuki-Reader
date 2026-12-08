package eu.kanade.presentation.more.settings.screen

import eu.kanade.tachiyomi.network.CloudflareSettingKeys
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.i18n.kmk.KMR

@Execution(ExecutionMode.CONCURRENT)
class CloudflareSettingsHostTest {

    @Test
    fun `cloudflare solve popup uses modular switch with shared key and kmr strings`() {
        val definition = CloudflareSettingsHost.cloudflareSolvePopup

        definition.key shouldBe CloudflareSettingKeys.SHOW_SOLVE_POPUP
        definition.key.default shouldBe true
        definition.titleRes shouldBe KMR.strings.pref_cloudflare_solve_popup
        definition.subtitleRes shouldBe KMR.strings.pref_cloudflare_solve_popup_summary
        CloudflareSettingsHost.items.single() shouldBe definition
        CloudflareSettingsHost.settingKeys.single() shouldBe CloudflareSettingKeys.SHOW_SOLVE_POPUP
    }
}
