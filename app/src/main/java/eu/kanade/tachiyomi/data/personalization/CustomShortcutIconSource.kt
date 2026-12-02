package eu.kanade.tachiyomi.data.personalization

/** The artwork source for a pinned shortcut, independent of the installed launcher alias. */
internal sealed interface CustomShortcutIconSource {
    data class BuiltInPreset(val presetId: String) : CustomShortcutIconSource

    data object ImportedImage : CustomShortcutIconSource

    data object DefaultIcon : CustomShortcutIconSource
}

/**
 * Resolves the shortcut artwork without touching Android resources or files.
 *
 * A valid built-in preset deliberately wins over a retained imported image. Unknown or restored
 * preset ids are ignored so an app update cannot leave the shortcut flow stuck on missing artwork.
 */
internal fun resolveCustomShortcutIconSource(
    storedPresetId: String,
    availablePresetIds: List<String>,
    hasImportedIcon: Boolean,
): CustomShortcutIconSource {
    val presetId = availablePresetIds.firstOrNull { it == storedPresetId }
    return when {
        presetId != null -> CustomShortcutIconSource.BuiltInPreset(presetId)
        hasImportedIcon -> CustomShortcutIconSource.ImportedImage
        else -> CustomShortcutIconSource.DefaultIcon
    }
}
