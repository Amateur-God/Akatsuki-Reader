package eu.kanade.tachiyomi.akatsuki.backup

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupHistory
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringSetPreferenceValue
import java.io.InputStream

// AK -->
/**
 * Turns a backup from the previous Akatsuki app (built on Hyoukan) into one this app restores like its own, before the
 * normal restore runs. A backup from Komikku, Mihon or this app passes through untouched ([transform] returns null).
 *
 * The old app's backup is a superset of Komikku's, so it parses as is, but restoring it as is would go wrong:
 * - Entries it moved onto its Akatsuki server sit under the server's copy of the extension's source id
 *   ([HyoukanSourceIds.serverSourceId]) and would restore as dead stubs. They are moved back to the extension's id, and
 *   an entry that is then there twice (the server copy and the original) is merged into one.
 * - Its subcategories number their order within the parent, so Komikku, which links entries to categories by order,
 *   would put entries in the wrong category. They become top-level categories named "Parent / Child", and entries are
 *   linked through the old app's category ids.
 * - Settings only the old app used are dropped ([HyoukanPreferenceKeys]).
 * - Data this app has no place for is dropped and counted in the [HyoukanImportReport]; custom covers are handed back
 *   for the restore to write.
 *
 * [knownSourceIds] are the source ids this app knows (installed sources and the extension repos' sources); the
 * backup's own sources are added to them. Only a server copy of one of these can be moved back.
 */
internal class HyoukanBackupTransformer(private val knownSourceIds: Collection<Long>) {

    /** Converts [backup] if it comes from the old app; null for any other backup. */
    fun transform(backup: Backup, legacy: HyoukanBackup): HyoukanImport? =
        if (isOldAppBackup(backup, legacy, knownSourceIds)) convert(backup, legacy) else null

    /** Converts [backup], which is known to come from the old app. Changes its entries and categories in place. */
    fun convert(backup: Backup, legacy: HyoukanBackup): HyoukanImport {
        val serverCopies = HyoukanSourceIds.serverCopies(candidateIds(knownSourceIds, backup))

        val report = HyoukanImportReport.Builder()
        val categoryOrders = flattenCategories(backup, legacy, report)

        // Per entry: the old app's extras, then the source move
        val covers = HashMap<BackupManga, () -> InputStream>()
        val wasServerCopy = HashSet<BackupManga>()
        backup.backupManga.forEachIndexed { index, manga ->
            val extra = legacy.backupManga.getOrNull(index)
            if (extra != null) {
                report.countDropped(extra)
                extra.customCover()?.let { covers[manga] = it }
                manga.categories = categoryOrders.ordersFor(manga.categories, extra.categoryIds)
            } else {
                manga.categories = categoryOrders.ordersFor(manga.categories, emptyList())
            }
            serverCopies[manga.source]?.let { extensionSource ->
                manga.source = extensionSource
                wasServerCopy += manga
                report.remappedEntries++
                // The old server served these covers, by its own entry ids
                if (manga.thumbnailUrl.orEmpty().contains(SERVER_COVER)) manga.thumbnailUrl = null
            }
            if (manga.thumbnailUrl.isNullOrBlank()) manga.thumbnailUrl = null
            // The old app tracked an entry with several accounts of one tracker; this app has one track per tracker
            manga.tracking = mergeTracking(manga.tracking, emptyList())
            manga.mergedMangaReferences.forEach { reference ->
                serverCopies[reference.mangaSourceId]?.let { reference.mangaSourceId = it }
            }
        }

        // An entry the old app had both on the server and from the extension is one entry here
        val entries = backup.backupManga
            .groupBy { it.source to it.url }
            .values
            .map { sameEntry ->
                if (sameEntry.size == 1) return@map sameEntry.single()
                report.mergedEntries += sameEntry.size - 1
                // The newest copy keeps its details; on a tie, the extension's own over the server copy
                val ordered = sameEntry.sortedWith(
                    compareByDescending<BackupManga> { it.version }
                        .thenByDescending { it.lastModifiedAt }
                        .thenBy { it in wasServerCopy },
                )
                val base = ordered.first()
                ordered.drop(1).forEach { base.mergeIn(it) }
                ordered.firstNotNullOfOrNull { covers[it] }?.let { covers[base] = it }
                base
            }

        // Covers no other copy had are fetched from the extension: once it is installed, or when the entry is opened
        entries
            .filter { it in wasServerCopy && it.thumbnailUrl == null }
            .forEach {
                it.initialized = false
                report.coversToFetch++
            }

        entries
            .filter { HyoukanSourceIds.isWithoutEquivalent(it.source) }
            .forEach { report.stubbed += HyoukanImportReport.StubbedEntry(it.title, stubKind(it.source)) }

        val restoredBackup = backup.copy(
            backupManga = entries,
            backupSources = backup.backupSources
                .map { source -> serverCopies[source.sourceId]?.let { BackupSource(source.name, it) } ?: source }
                .distinctBy { it.sourceId },
            backupPreferences = backup.backupPreferences.filterNot { HyoukanPreferenceKeys.isDropped(it.key) }
                .also { report.droppedPreferences = backup.backupPreferences.size - it.size }
                .map { it.withSourcesMoved(serverCopies) },
            backupSourcePreferences = sourcePreferences(backup, serverCopies),
            backupSavedSearches = backup.backupSavedSearches.map { search ->
                serverCopies[search.source]?.let { search.copy(source = it) } ?: search
            },
            backupFeeds = backup.backupFeeds.map { feed ->
                feed.copy(
                    source = serverCopies[feed.source] ?: feed.source,
                    savedSearch = feed.savedSearch?.let { search ->
                        serverCopies[search.source]?.let { search.copy(source = it) } ?: search
                    },
                )
            },
        )
        report.droppedSeriesGroups = legacy.backupSeriesGroups.size
        return HyoukanImport(
            backup = restoredBackup,
            customCovers = entries.mapNotNull { manga -> covers[manga]?.let { (manga.source to manga.url) to it } }.toMap(),
            report = report.build(),
        )
    }

    /**
     * Makes every category top-level with a unique order, naming a subcategory "Parent / Child", and returns how to
     * link entries to them.
     */
    private fun flattenCategories(
        backup: Backup,
        legacy: HyoukanBackup,
        report: HyoukanImportReport.Builder,
    ): CategoryOrders {
        val categories = backup.backupCategories
        val extras = categories.indices.map { legacy.backupCategories.getOrNull(it) ?: HyoukanCategory() }
        extras.forEach { extra ->
            if (extra.hasRules()) report.droppedCategoryRules++
            if (extra.hasSyncMetadata()) report.droppedCategorySyncMetadata++
        }
        val idOf = categories.indices.associateWith { extras[it].id }
        val indexById = categories.indices.filter { idOf[it] != 0L }.associateBy { idOf.getValue(it) }
        fun parentIndex(index: Int): Int? = extras[index].parentId.takeIf { it != 0L }?.let { indexById[it] }

        fun path(index: Int): List<Int> {
            val path = mutableListOf(index)
            var parent = parentIndex(index)
            // A parent chain that loops (a damaged backup) stops at the first repeat
            while (parent != null && parent !in path) {
                path.add(0, parent)
                parent = parentIndex(parent)
            }
            return path
        }

        val paths = categories.indices.associateWith(::path)
        // Parents before their children, each level in its old order
        val ordered = categories.indices.sortedWith { a, b ->
            val pa = paths.getValue(a).map { categories[it].order }
            val pb = paths.getValue(b).map { categories[it].order }
            pa.zip(pb).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x.compareTo(y) } ?: pa.size.compareTo(pb.size)
        }
        val oldTopLevelOrders = categories.indices.filter { parentIndex(it) == null }
            .associate { categories[it].order to it }
        val newOrderOfIndex = ordered.withIndex().associate { (newOrder, index) -> index to newOrder.toLong() }

        backup.backupCategories = ordered.map { index ->
            val path = paths.getValue(index)
            if (path.size > 1) report.flattenedSubcategories++
            BackupCategory(
                name = path.joinToString(" / ") { categories[it].name },
                order = newOrderOfIndex.getValue(index),
                id = categories[index].id,
                flags = categories[index].flags,
                hidden = categories[index].hidden,
            )
        }
        return CategoryOrders(
            byId = indexById.mapValues { (_, index) -> newOrderOfIndex.getValue(index) },
            byOldTopLevelOrder = oldTopLevelOrders.mapValues { (_, index) -> newOrderOfIndex.getValue(index) },
        )
    }

    private class CategoryOrders(val byId: Map<Long, Long>, val byOldTopLevelOrder: Map<Long, Long>) {
        /**
         * The new orders of an entry's categories: through the old app's category ids when it wrote them (its
         * orders repeat across parents), otherwise through its orders, which then name top-level categories.
         */
        fun ordersFor(oldOrders: List<Long>, categoryIds: List<Long>): List<Long> =
            if (categoryIds.isNotEmpty()) {
                categoryIds.mapNotNull { byId[it] }.distinct()
            } else {
                oldOrders.mapNotNull { byOldTopLevelOrder[it] }.distinct()
            }
    }

    /**
     * Source settings follow the move too. Where the extension has its own settings in the backup, those are kept
     * and the server copy's dropped.
     */
    private fun sourcePreferences(backup: Backup, serverCopies: Map<Long, Long>) =
        backup.backupSourcePreferences
            .map { preferences ->
                val id = preferences.sourceKey.removePrefix(SOURCE_KEY_PREFIX).toLongOrNull()
                val extensionSource = id?.let { serverCopies[it] }
                if (extensionSource == null) {
                    preferences to false
                } else {
                    preferences.copy(sourceKey = SOURCE_KEY_PREFIX + extensionSource) to true
                }
            }
            // The extension's own settings first, so distinctBy keeps them over a moved server copy's
            .sortedBy { (_, moved) -> moved }
            .map { (preferences, _) -> preferences }
            .distinctBy { it.sourceKey }

    private fun stubKind(source: Long) = when {
        source == HyoukanSourceIds.SERVER_LIBRARY -> HyoukanImportReport.StubKind.SERVER_LIBRARY
        source == HyoukanSourceIds.BUILT_IN_KOMGA -> HyoukanImportReport.StubKind.BUILT_IN_KOMGA
        else -> HyoukanImportReport.StubKind.NOVEL_PLUGIN
    }

    companion object {
        private const val SOURCE_KEY_PREFIX = "source_"

        /**
         * Whether [backup] comes from the old app: it has fields only the old app writes, or entries on its server
         * copy of a source this app or the backup knows ([knownSourceIds]).
         */
        fun isOldAppBackup(backup: Backup, legacy: HyoukanBackup, knownSourceIds: Collection<Long>): Boolean {
            if (hasOldAppData(legacy)) return true
            val serverCopies = HyoukanSourceIds.serverCopies(candidateIds(knownSourceIds, backup))
            return backup.backupManga.any { it.source in serverCopies }
        }

        /** Every source id the backup or this app knows, so a server copy of any of them can be moved back. */
        private fun candidateIds(knownSourceIds: Collection<Long>, backup: Backup): Set<Long> = buildSet {
            addAll(knownSourceIds)
            backup.backupSources.mapTo(this) { it.sourceId }
            backup.backupManga.mapTo(this) { it.source }
            backup.backupManga.forEach { manga -> manga.mergedMangaReferences.mapTo(this) { it.mangaSourceId } }
        }

        /**
         * Data only the old app writes: it puts the translate and upscale flags on every entry. Other backups use some
         * of the old app's other numbers for their own fields (Suwayomi's categories carry 601-603), so those are not
         * looked at here.
         */
        private fun hasOldAppData(legacy: HyoukanBackup): Boolean =
            legacy.backupSeriesGroups.isNotEmpty() ||
                legacy.backupCategories.any { it.parentId != 0L } ||
                legacy.backupManga.any { extra ->
                    extra.translateEnabled != null || extra.upscaleEnabled != null || extra.categoryIds.isNotEmpty()
                }
    }
}

/**
 * An app setting that names sources, with the old app's server copies changed to the extensions' own ids. The formats
 * are those of SourcePreferences: a set of ids, a set of "id|category", a comma-separated list of ids.
 */
internal fun BackupPreference.withSourcesMoved(serverCopies: Map<Long, Long>): BackupPreference {
    fun move(id: String) = id.toLongOrNull()?.let { serverCopies[it] }?.toString() ?: id
    val value = value
    val moved = when {
        key in SOURCE_ID_SETS && value is StringSetPreferenceValue ->
            StringSetPreferenceValue(value.value.mapTo(LinkedHashSet(), ::move))
        key == SOURCE_CATEGORY_SET && value is StringSetPreferenceValue ->
            StringSetPreferenceValue(
                value.value.mapTo(LinkedHashSet()) { entry ->
                    if ('|' in entry) move(entry.substringBefore('|')) + "|" + entry.substringAfter('|') else entry
                },
            )
        key == SOURCE_ID_LIST && value is StringPreferenceValue ->
            StringPreferenceValue(value.value.split(",").map(::move).distinct().joinToString(","))
        else -> return this
    }
    return copy(value = moved)
}

private val SERVER_COVER = Regex("""^https?://[^/]+/api/v1/manga/\d+/thumbnail""")

private val SOURCE_ID_SETS = setOf("hidden_catalogues", "pinned_catalogues", "data_saver_excluded")
private const val SOURCE_CATEGORY_SET = "sources_tab_source_categories"
private const val SOURCE_ID_LIST = "migration_sources"

/** Folds [other], another copy of the same entry, into this one, which keeps its own details. */
internal fun BackupManga.mergeIn(other: BackupManga) {
    favorite = favorite || other.favorite
    dateAdded = listOf(dateAdded, other.dateAdded).filter { it > 0 }.minOrNull() ?: 0
    favoriteModifiedAt = listOfNotNull(favoriteModifiedAt, other.favoriteModifiedAt).maxOrNull()
    if (notes.isBlank()) notes = other.notes
    if (thumbnailUrl == null) thumbnailUrl = other.thumbnailUrl
    if (fetchInterval >= 0 && other.fetchInterval < 0) fetchInterval = other.fetchInterval
    if (scanlatorPriority.isEmpty() && blacklistedChapters.isEmpty() && scanlatorRangeRules.isEmpty()) {
        scanlatorPriority = other.scanlatorPriority
        blacklistedChapters = other.blacklistedChapters
        scanlatorRangeRules = other.scanlatorRangeRules
    }
    excludedScanlators = (excludedScanlators + other.excludedScanlators).distinct()
    categories = (categories + other.categories).distinct()
    chapters = mergeChapters(chapters, other.chapters)
    history = mergeHistory(history, other.history)
    tracking = mergeTracking(tracking, other.tracking)
}

/** Each chapter once, with the most progress either copy has. */
private fun mergeChapters(mine: List<BackupChapter>, theirs: List<BackupChapter>): List<BackupChapter> {
    val byUrl = LinkedHashMap<String, BackupChapter>()
    mine.forEach { byUrl.putIfAbsent(it.url, it) }
    theirs.forEach { other ->
        val chapter = byUrl[other.url]
        if (chapter == null) {
            byUrl[other.url] = other
            return@forEach
        }
        chapter.read = chapter.read || other.read
        chapter.bookmark = chapter.bookmark || other.bookmark
        chapter.lastPageRead = maxOf(chapter.lastPageRead, other.lastPageRead)
        chapter.dateFetch = listOf(chapter.dateFetch, other.dateFetch).filter { it > 0 }.minOrNull() ?: 0
        chapter.dateUpload = maxOf(chapter.dateUpload, other.dateUpload)
        chapter.lastModifiedAt = maxOf(chapter.lastModifiedAt, other.lastModifiedAt)
        chapter.version = maxOf(chapter.version, other.version)
    }
    return byUrl.values.toList()
}

private fun mergeHistory(mine: List<BackupHistory>, theirs: List<BackupHistory>): List<BackupHistory> =
    (mine + theirs)
        .groupBy { it.url }
        .map { (url, entries) ->
            BackupHistory(url, entries.maxOf { it.lastRead }, entries.maxOf { it.readDuration })
        }

/** One track per tracker: the one further along. */
private fun mergeTracking(mine: List<BackupTracking>, theirs: List<BackupTracking>): List<BackupTracking> =
    (mine + theirs)
        .groupBy { it.syncId }
        .map { (_, tracks) -> tracks.maxBy { it.lastChapterRead } }

private fun HyoukanCategory.hasRules() = trackStatus != null || updateInterval != null || type != null || excludeFromAll

private fun HyoukanCategory.hasSyncMetadata() = version != 0L || uid != 0L || lastModifiedAt != 0L

/** What became of a backup from the old app. */
internal class HyoukanImport(
    val backup: Backup,
    /** Custom covers by (source, url), for the restore to write once the entries exist. */
    val customCovers: Map<Pair<Long, String>, () -> InputStream>,
    val report: HyoukanImportReport,
)
// AK <--
