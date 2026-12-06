package eu.kanade.tachiyomi.data.backup.restore.restorers

fun isRelocatedMangaPreferenceKey(key: String): Boolean =
    key.startsWith("yakuyomi_translate_manga_") || key.startsWith("upscale_manga_")

fun restorePerMangaSettings(
    mangaId: Long,
    translateEnabled: Boolean?,
    upscaleEnabled: Boolean?,
    setTranslateEnabled: (Long, Boolean) -> Unit,
    setUpscaleEnabled: (Long, Boolean) -> Unit,
) {
    translateEnabled?.let { setTranslateEnabled(mangaId, it) }
    upscaleEnabled?.let { setUpscaleEnabled(mangaId, it) }
}
