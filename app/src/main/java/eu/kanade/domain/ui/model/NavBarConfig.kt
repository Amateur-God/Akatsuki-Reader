package eu.kanade.domain.ui.model

import dev.icerock.moko.resources.StringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR

enum class NavBarStyle(val titleRes: StringResource) {
    DOCKED(KMR.strings.pref_navbar_style_docked),
    FLOATING(KMR.strings.pref_navbar_style_floating),
}

enum class NavLabelMode(val titleRes: StringResource) {
    ALWAYS(KMR.strings.pref_navbar_labels_always),
    SELECTED_ONLY(KMR.strings.pref_navbar_labels_selected),
    NEVER(KMR.strings.pref_navbar_labels_never),
}

enum class NavTabId(
    val storageKey: String,
    val titleRes: StringResource,
    val lockedVisible: Boolean = false,
) {
    LIBRARY("library", MR.strings.label_library),
    UPDATES("updates", MR.strings.label_recent_updates),
    HISTORY("history", MR.strings.label_recent_manga),
    BROWSE("browse", MR.strings.browse),
    MORE("more", MR.strings.label_more, lockedVisible = true),
    ;

    companion object {
        val defaultOrder: List<NavTabId> = entries.toList()

        fun fromStorageKey(key: String): NavTabId? =
            entries.firstOrNull { it.storageKey == key.trim() }
    }
}
