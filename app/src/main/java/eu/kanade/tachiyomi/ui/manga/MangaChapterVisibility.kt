package eu.kanade.tachiyomi.ui.manga

import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.applyScanlatorVisibility
import tachiyomi.domain.manga.model.Manga

// KMK -->
/**
 * Turns the chapters stored for [this] manga into the list the details screen shows.
 *
 * The screen assembles that list twice: once as the first snapshot while it loads, and once for
 * every [MangaDetailsPipeline] emission. Both go through this function so the snapshot cannot
 * skip the blacklist or the smart merge the live emissions apply (issue #153: an entry opened
 * with smart merge on listed every scanlator until the preference was toggled, because the
 * first snapshot bypassed these rules).
 */
internal fun Manga.chaptersForDisplay(
    chapters: List<Chapter>,
    mergeEnabled: Boolean,
): List<Chapter> = chapters.applyScanlatorVisibility(
    priority = scanlatorPriority,
    blacklistedChapters = blacklistedChapters,
    rangeRules = scanlatorRangeRules,
    mergeEnabled = mergeEnabled,
)
// KMK <--
