package tachiyomi.domain.manga.model

// AK -->
/**
 * Size limits for a series' scanlator settings read from a backup or a sync, which come from outside the app. They are
 * far above what the settings screens produce (a blacklist key is at most about 340 characters, see
 * ChapterBlacklist.kt), so only a damaged or hostile backup reaches them.
 */
object ScanlatorSettingsLimits {
    const val MAX_PRIORITY_ENTRIES = 500
    const val MAX_BLACKLIST_ENTRIES = 20_000
    const val MAX_RANGE_RULE_ENTRIES = 500
    const val MAX_ENTRY_LENGTH = 1_024
}

/**
 * This list as a backup may restore it: blank entries, entries over [ScanlatorSettingsLimits.MAX_ENTRY_LENGTH] and
 * repeats dropped (the first of each kept, in order), then at most [maxEntries].
 */
fun List<String>.limitedForRestore(maxEntries: Int): List<String> = asSequence()
    .filter { it.isNotBlank() && it.length <= ScanlatorSettingsLimits.MAX_ENTRY_LENGTH }
    .distinct()
    .take(maxEntries)
    .toList()
// AK <--
