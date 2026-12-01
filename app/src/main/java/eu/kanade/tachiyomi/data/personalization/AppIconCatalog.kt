package eu.kanade.tachiyomi.data.personalization

import androidx.annotation.DrawableRes
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.R
import tachiyomi.i18n.kmk.KMR

/** Resource-only launcher icon definition, kept separate from Android's [android.content.ComponentName]. */
internal data class AppIconDefinition(
    val id: String,
    val componentSuffix: String,
    val mipmapName: String,
    @DrawableRes val preview: Int,
    val labelRes: StringResource,
    val defaultEnabled: Boolean = false,
)

internal val appIconDefinitions = listOf(
    AppIconDefinition(
        id = AppIconManager.DEFAULT_ICON_ID,
        componentSuffix = "MainActivityDefault",
        mipmapName = "ic_launcher",
        preview = R.mipmap.ic_launcher,
        labelRes = KMR.strings.pref_app_icon_default,
        defaultEnabled = true,
    ),
    AppIconDefinition(
        id = "midnight",
        componentSuffix = "MainActivityMidnight",
        mipmapName = "ic_launcher_midnight",
        preview = R.mipmap.ic_launcher_midnight,
        labelRes = KMR.strings.pref_app_icon_midnight,
    ),
    AppIconDefinition(
        id = "sakura",
        componentSuffix = "MainActivitySakura",
        mipmapName = "ic_launcher_sakura",
        preview = R.mipmap.ic_launcher_sakura,
        labelRes = KMR.strings.pref_app_icon_sakura,
    ),
    AppIconDefinition(
        id = "ocean",
        componentSuffix = "MainActivityOcean",
        mipmapName = "ic_launcher_ocean",
        preview = R.mipmap.ic_launcher_ocean,
        labelRes = KMR.strings.pref_app_icon_ocean,
    ),
    AppIconDefinition(
        id = "ember",
        componentSuffix = "MainActivityEmber",
        mipmapName = "ic_launcher_ember",
        preview = R.mipmap.ic_launcher_ember,
        labelRes = KMR.strings.pref_app_icon_ember,
    ),
    AppIconDefinition(
        id = "paper",
        componentSuffix = "MainActivityPaper",
        mipmapName = "ic_launcher_paper",
        preview = R.mipmap.ic_launcher_paper,
        labelRes = KMR.strings.pref_app_icon_paper,
    ),
    AppIconDefinition(
        id = "legacy_houri",
        componentSuffix = "MainActivityLegacy",
        mipmapName = "ic_launcher_legacy",
        preview = R.mipmap.ic_launcher_legacy,
        labelRes = KMR.strings.pref_app_icon_legacy,
    ),
)
