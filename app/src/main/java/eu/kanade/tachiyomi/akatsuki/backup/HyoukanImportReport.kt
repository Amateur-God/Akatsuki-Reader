package eu.kanade.tachiyomi.akatsuki.backup

// AK -->
/**
 * What [HyoukanBackupTransformer] did to a backup from the previous Akatsuki app: what was moved, merged and kept as
 * a stub, and what this app has no place for and dropped. The restore writes it into its log ([lines]).
 */
internal data class HyoukanImportReport(
    /** Entries moved from the old app's server copy of a source back to the extension's own id. */
    val remappedEntries: Int,
    /** Entries folded into another copy of the same entry. */
    val mergedEntries: Int,
    /** Entries whose cover only the old server had: it has to be fetched from their extension. */
    val coversToFetch: Int,
    /** Subcategories made top-level categories named "Parent / Child". */
    val flattenedSubcategories: Int,
    /** Entries on old-app sources this app has nothing for: they restore as stubs. */
    val stubbed: List<StubbedEntry>,
    val droppedPreferences: Int,
    val dropped: Map<Dropped, Int>,
) {
    data class StubbedEntry(val title: String, val kind: StubKind)

    enum class StubKind(val label: String) {
        SERVER_LIBRARY("Akatsuki server library"),
        BUILT_IN_KOMGA("built-in Komga source"),
        NOVEL_PLUGIN("novel plugin"),
    }

    /** Old-app data this app has no place for. */
    enum class Dropped(val label: String) {
        REREAD("Entries with reread data"),
        LIGHT_NOVEL("Light novel marks"),
        TRANSLATE("Entries with translation on"),
        UPSCALE("Entries with upscaling on"),
        PAGE_BOOKMARKS("Page bookmarks"),
        BOOKMARK_COLORS("Chapter bookmark colors"),
        TRACKER_ACCOUNTS("Tracker account choices (this app has one account per tracker)"),
        TRACKER_REREADS("Tracker reread counts"),
        SERIES_GROUPS("Series groups"),
        CATEGORY_RULES("Category rules (track status, update interval, type, excluded from all)"),
        CATEGORY_SYNC_METADATA("Category sync metadata"),
    }

    /** The report as lines of text for the restore log. */
    fun lines(): List<String> = buildList {
        add("Backup from the previous Akatsuki app")
        add("Entries moved from the Akatsuki server back to their extension: $remappedEntries")
        add("Entries merged with another copy of the same entry: $mergedEntries")
        if (coversToFetch > 0) add("Covers that were on the Akatsuki server, fetched again from the extensions: $coversToFetch")
        if (flattenedSubcategories > 0) add("Subcategories turned into \"Parent / Child\" categories: $flattenedSubcategories")
        add("Settings only the previous app used, not restored: $droppedPreferences")
        dropped.filterValues { it > 0 }.forEach { (kind, count) -> add("Not restored, no equivalent here: ${kind.label}: $count") }
        if (stubbed.isNotEmpty()) {
            add("Entries on sources this app has no equivalent for (restored as stubs: re-add or migrate them):")
            stubbed.forEach { add("  ${it.title} [${it.kind.label}]") }
        }
    }

    class Builder {
        var remappedEntries = 0
        var mergedEntries = 0
        var coversToFetch = 0
        var flattenedSubcategories = 0
        var droppedPreferences = 0
        var droppedSeriesGroups = 0
        var droppedCategoryRules = 0
        var droppedCategorySyncMetadata = 0
        val stubbed = mutableListOf<StubbedEntry>()
        private val dropped = Dropped.entries.associateWith { 0 }.toMutableMap()

        /** Counts what [extra], the old app's fields of one entry, holds that this app has no place for. */
        fun countDropped(extra: HyoukanManga) {
            if (extra.rereadCount != 0 || extra.rereading || extra.rereadStartedAt != 0L) add(Dropped.REREAD)
            if (extra.isLightNovel) add(Dropped.LIGHT_NOVEL)
            if (extra.translateEnabled == true) add(Dropped.TRANSLATE)
            if (extra.upscaleEnabled == true) add(Dropped.UPSCALE)
            add(Dropped.PAGE_BOOKMARKS, extra.pageBookmarks.size)
            add(Dropped.BOOKMARK_COLORS, extra.chapters.count { it.bookmarkColor != 0 })
            add(Dropped.TRACKER_ACCOUNTS, extra.tracking.count { it.accountId.isNotBlank() })
            add(Dropped.TRACKER_REREADS, extra.tracking.count { it.rereadCount != 0 })
        }

        private fun add(kind: Dropped, count: Int = 1) {
            dropped[kind] = dropped.getValue(kind) + count
        }

        fun build() = HyoukanImportReport(
            remappedEntries = remappedEntries,
            mergedEntries = mergedEntries,
            coversToFetch = coversToFetch,
            flattenedSubcategories = flattenedSubcategories,
            stubbed = stubbed.toList(),
            droppedPreferences = droppedPreferences,
            dropped = dropped + mapOf(
                Dropped.SERIES_GROUPS to droppedSeriesGroups,
                Dropped.CATEGORY_RULES to droppedCategoryRules,
                Dropped.CATEGORY_SYNC_METADATA to droppedCategorySyncMetadata,
            ),
        )
    }
}
// AK <--
