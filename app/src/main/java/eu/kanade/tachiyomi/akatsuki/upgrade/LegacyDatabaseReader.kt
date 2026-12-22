package eu.kanade.tachiyomi.akatsuki.upgrade

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanBackup
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanCategory
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanChapter
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanManga
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanPageBookmark
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanSeriesGroup
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanTracking
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupFlatMetadata
import eu.kanade.tachiyomi.data.backup.models.BackupHistory
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupMergedMangaReference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import eu.kanade.tachiyomi.data.backup.models.metadata.BackupSearchMetadata
import eu.kanade.tachiyomi.data.backup.models.metadata.BackupSearchTag
import eu.kanade.tachiyomi.data.backup.models.metadata.BackupSearchTitle
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

// AK -->
/** The old app's library as its own backup would hold it. */
internal class LegacyLibrary(
    val backup: Backup,
    /** What the old app's backup has beyond this app's, by the same order of entries and categories. */
    val extras: HyoukanBackup,
    /** Every source id the old app knew, for tracing entries on its server back to their extension. */
    val knownSourceIds: Set<Long>,
)

/**
 * Reads the previous Akatsuki app's database into the backup that app would have written (its backup creators, ported
 * to plain SQL because this app's queries are for another schema).
 *
 * All of its releases have the table names used here. Tables and columns added between them (up to schema 75) read as
 * empty where a database does not have them yet.
 *
 * @param customCoverOf the custom cover's file of an entry, by its id in this database.
 */
internal class LegacyDatabaseReader(
    private val connection: SQLiteConnection,
    private val customCoverOf: (Long) -> File? = { null },
) {
    private val tables = query("SELECT name FROM sqlite_master WHERE type = 'table'") { it.text("name") }.toSet()

    fun read(): LegacyLibrary {
        check("manga" in tables && "chapter" in tables) { "Not a database of the previous Akatsuki app" }

        val categories = query("SELECT * FROM category WHERE id > 0 ORDER BY parent_id, `order`, id", ::readCategory)
        // The library, entries read without being in it, and both sides of merged entries
        val entries = query(
            """
            SELECT * FROM manga
            WHERE user_favorite_at IS NOT NULL
            OR id IN (SELECT manga_id FROM chapter WHERE user_read = 1 OR user_last_page_read != 0)
            OR id IN (SELECT merge_id FROM merged)
            OR id IN (SELECT manga_id FROM merged)
            ORDER BY id
            """,
            ::readManga,
        )
        val sourceNames = queryIfPresent("source", "SELECT * FROM source") { it.long("id") to it.text("name") }.toMap()
        val usedSources = entries.mapTo(LinkedHashSet()) { (manga, _) -> manga.source }

        return LegacyLibrary(
            backup = Backup(
                backupManga = entries.map { (manga, _) -> manga },
                backupCategories = categories.map { (category, _) -> category },
                backupSources = usedSources.map { BackupSource(sourceNames[it] ?: it.toString(), it) },
                backupExtensionStores = readExtensionStores(),
                backupSavedSearches = readSavedSearches(),
                backupFeeds = readFeeds(),
            ),
            extras = HyoukanBackup(
                backupManga = entries.map { (_, extra) -> extra },
                backupCategories = categories.map { (_, extra) -> extra },
                backupSeriesGroups = queryIfPresent("series_group", "SELECT * FROM series_group") {
                    HyoukanSeriesGroup(it.text("name"))
                },
            ),
            knownSourceIds = usedSources + sourceNames.keys +
                query("SELECT DISTINCT source_id FROM manga") { it.long("source_id") },
        )
    }

    private fun readCategory(row: Row): Pair<BackupCategory, HyoukanCategory> =
        BackupCategory(
            name = row.text("name"),
            order = row.long("order"),
            id = row.long("id"),
            flags = row.long("flags"),
            hidden = row.boolean("hidden"),
        ) to HyoukanCategory(
            id = row.long("id"),
            parentId = row.long("parent_id"),
            trackStatus = row.longOrNull("track_status")?.toInt(),
            updateInterval = row.longOrNull("update_interval")?.toInt(),
            type = row.longOrNull("type")?.toInt(),
            excludeFromAll = row.boolean("exclude_from_all"),
            version = row.long("version"),
            uid = row.long("uid"),
            lastModifiedAt = row.long("last_modified_at"),
        )

    private fun readManga(row: Row): Pair<BackupManga, HyoukanManga> {
        val id = row.long("id")
        val favoriteAt = row.longOrNull("user_favorite_at")
        val viewerFlags = row.long("user_reader_flags").toInt()
        val manga = BackupManga(
            source = row.long("source_id"),
            url = row.text("remote_url"),
            title = row.text("remote_title"),
            artist = row.textOrNull("remote_artist"),
            author = row.textOrNull("remote_author"),
            description = row.textOrNull("remote_description"),
            genre = row.list("remote_genre"),
            status = row.long("remote_status").toInt(),
            thumbnailUrl = row.textOrNull("remote_cover"),
            dateAdded = favoriteAt ?: 0,
            viewer = viewerFlags and ReadingMode.MASK,
            favorite = favoriteAt != null,
            chapterFlags = row.long("user_chapter_flags").toInt(),
            viewer_flags = viewerFlags,
            updateStrategy = UpdateStrategy.entries
                .getOrElse(row.long("remote_update_strategy").toInt()) { UpdateStrategy.ALWAYS_UPDATE },
            lastModifiedAt = row.long("last_modified_at"),
            favoriteModifiedAt = row.longOrNull("favorite_modified_at"),
            version = row.long("version"),
            notes = row.text("user_notes"),
            initialized = row.boolean("state_initialized"),
            // Only a manual interval, which is negative; this app works out the others itself
            fetchInterval = row.long("state_chapter_fetch_interval").toInt().coerceAtMost(0),
            scanlatorPriority = row.list("scanlator_priority"),
            blacklistedChapters = decodeBlacklist(row.text("blacklisted_chapters")),
            scanlatorRangeRules = row.list("scanlator_range_rules"),
        )
        row.blobOrNull("remote_memo")?.let { manga.memo = it }

        val chapters = query("SELECT * FROM chapter WHERE manga_id = $id ORDER BY remote_order", ::readChapter)
        val tracks = query("SELECT * FROM manga_track WHERE manga_id = $id", ::readTrack)
        val categories = query(
            """
            SELECT category.id AS id, category.`order` AS `order` FROM manga_category
            JOIN category ON category.id = manga_category.category_id
            WHERE manga_category.manga_id = $id AND category.id > 0
            """,
        ) { it.long("id") to it.long("order") }
        manga.chapters = chapters.map { (chapter, _) -> chapter }
        manga.tracking = tracks.map { (track, _) -> track }
        manga.categories = categories.map { (_, order) -> order }
        manga.history = query(
            """
            SELECT chapter.remote_url AS url, history.read_at AS read_at, history.read_duration AS read_duration
            FROM history JOIN chapter ON chapter.id = history.chapter_id
            WHERE chapter.manga_id = $id
            """,
        ) { BackupHistory(it.text("url"), it.long("read_at"), it.long("read_duration")) }
        manga.excludedScanlators = query("SELECT scanlator FROM excluded_scanlator WHERE manga_id = $id") {
            it.text("scanlator")
        }
        manga.mergedMangaReferences = query("SELECT * FROM merged WHERE merge_id = $id", ::readMergedReference)
        manga.flatMetadata = readFlatMetadata(id)
        readCustomInfo(id, manga)

        val extra = HyoukanManga(
            chapters = chapters.map { (_, extra) -> extra },
            tracking = tracks.map { (_, extra) -> extra },
            rereadCount = row.long("reread_count").toInt(),
            rereading = row.boolean("rereading"),
            rereadStartedAt = row.long("reread_started_at"),
            categoryIds = categories.map { (categoryId, _) -> categoryId },
            isLightNovel = row.boolean("is_light_novel"),
            pageBookmarks = queryIfPresent("page_bookmark", "SELECT * FROM page_bookmark WHERE manga_id = $id") {
                HyoukanPageBookmark(pageIndex = it.long("page_index").toInt())
            },
        )
        extra.customCoverFile = customCoverOf(id)?.takeIf { it.isFile && it.length() > 0 }
        return manga to extra
    }

    private fun readChapter(row: Row): Pair<BackupChapter, HyoukanChapter> {
        val chapter = BackupChapter(
            url = row.text("remote_url"),
            name = row.text("remote_name"),
            scanlator = row.textOrNull("remote_scanlator"),
            read = row.boolean("user_read"),
            bookmark = row.boolean("user_bookmark"),
            lastPageRead = row.long("user_last_page_read"),
            dateFetch = row.long("state_date_fetch"),
            dateUpload = row.long("remote_date_upload"),
            chapterNumber = row.double("remote_chapter_number").toFloat(),
            sourceOrder = row.long("remote_order"),
            lastModifiedAt = row.long("last_modified_at"),
            version = row.long("version"),
        )
        row.blobOrNull("remote_memo")?.let { chapter.memo = it }
        return chapter to HyoukanChapter(bookmarkColor = row.long("user_bookmark_color").toInt())
    }

    private fun readTrack(row: Row): Pair<BackupTracking, HyoukanTracking> =
        BackupTracking(
            syncId = row.long("tracker_id").toInt(),
            libraryId = row.long("library_id"),
            trackingUrl = row.text("remote_url"),
            title = row.text("title"),
            lastChapterRead = row.double("last_chapter_read").toFloat(),
            totalChapters = row.long("total_chapters").toInt(),
            score = row.double("score").toFloat(),
            status = row.long("status").toInt(),
            startedReadingDate = row.long("start_date"),
            finishedReadingDate = row.long("finish_date"),
            private = row.boolean("private"),
            mediaId = row.long("remote_id"),
        ) to HyoukanTracking(
            rereadCount = row.long("reread_count").toInt(),
            accountId = row.text("account_id"),
        )

    private fun readMergedReference(row: Row) = BackupMergedMangaReference(
        isInfoManga = row.boolean("info_manga"),
        getChapterUpdates = row.boolean("get_chapter_updates"),
        chapterSortMode = row.long("chapter_sort_mode").toInt(),
        chapterPriority = row.long("chapter_priority").toInt(),
        downloadChapters = row.boolean("download_chapters"),
        mergeUrl = row.text("merge_url"),
        mangaUrl = row.text("manga_url"),
        mangaSourceId = row.long("manga_source"),
    )

    private fun readFlatMetadata(mangaId: Long): BackupFlatMetadata? {
        val metadata = query("SELECT * FROM search_metadata WHERE manga_id = $mangaId") {
            BackupSearchMetadata(
                uploader = it.textOrNull("uploader"),
                extra = it.text("extra"),
                indexedExtra = it.textOrNull("indexed_extra"),
                extraVersion = it.long("extra_version").toInt(),
            )
        }.firstOrNull() ?: return null
        return BackupFlatMetadata(
            searchMetadata = metadata,
            searchTags = query("SELECT * FROM search_tags WHERE manga_id = $mangaId") {
                BackupSearchTag(it.textOrNull("namespace"), it.text("name"), it.long("type").toInt())
            },
            searchTitles = query("SELECT * FROM search_titles WHERE manga_id = $mangaId") {
                BackupSearchTitle(it.text("title"), it.long("type").toInt())
            },
        )
    }

    private fun readCustomInfo(mangaId: Long, manga: BackupManga) {
        queryIfPresent("custom_manga_info", "SELECT * FROM custom_manga_info WHERE manga_id = $mangaId") { row ->
            manga.customTitle = row.textOrNull("title")
            manga.customArtist = row.textOrNull("artist")
            manga.customAuthor = row.textOrNull("author")
            manga.customThumbnailUrl = row.textOrNull("thumbnail_url")
            manga.customDescription = row.textOrNull("description")
            manga.customGenre = row.textOrNull("genre")?.let(::decodeList)
            manga.customStatus = row.long("status").toInt()
        }
    }

    private fun readExtensionStores(): List<BackupExtensionStore> =
        queryIfPresent("extension_store", "SELECT * FROM extension_store") {
            BackupExtensionStore(
                indexUrl = it.text("index_url"),
                name = it.text("name"),
                badgeLabel = it.text("badge_label"),
                signingKey = it.text("signing_key"),
                contactWebsite = it.text("contact_website"),
                contactDiscord = it.textOrNull("contact_discord"),
                isLegacy = it.boolean("is_legacy"),
                extensionListUrl = it.textOrNull("extension_list_url"),
            )
        }

    private fun readSavedSearches(): List<BackupSavedSearch> = query("SELECT * FROM saved_search ORDER BY _id") {
        BackupSavedSearch(
            name = it.text("name"),
            query = it.text("query"),
            filterList = it.textOrNull("filters_json") ?: "[]",
            source = it.long("source"),
        )
    }

    private fun readFeeds(): List<BackupFeed> = query(
        """
        SELECT feed_saved_search.source AS source, feed_saved_search.global AS global, saved_search.name AS name,
            saved_search.query AS query, saved_search.filters_json AS filters_json
        FROM feed_saved_search LEFT JOIN saved_search ON saved_search._id = feed_saved_search.saved_search
        ORDER BY feed_saved_search.feed_order, feed_saved_search._id
        """,
    ) { row ->
        BackupFeed(
            source = row.long("source"),
            global = row.boolean("global"),
            savedSearch = row.textOrNull("name")?.let { name ->
                BackupSavedSearch(
                    name = name,
                    query = row.text("query"),
                    filterList = row.textOrNull("filters_json") ?: "[]",
                    source = row.long("source"),
                )
            },
        )
    }

    private fun <T> queryIfPresent(table: String, sql: String, read: (Row) -> T): List<T> =
        if (table in tables) query(sql, read) else emptyList()

    private fun <T> query(sql: String, read: (Row) -> T): List<T> {
        val statement = connection.prepare(sql.trimIndent())
        try {
            val row = Row(statement)
            return buildList {
                while (statement.step()) add(read(row))
            }
        } finally {
            statement.close()
        }
    }

    /** The statement's current row, by column name. A column this database does not have reads as null, 0 or empty. */
    private class Row(private val statement: SQLiteStatement) {
        private val columns = statement.getColumnNames().withIndex().associate { (index, name) -> name to index }

        private inline fun <T> read(name: String, get: (Int) -> T): T? {
            val index = columns[name] ?: return null
            return if (statement.isNull(index)) null else get(index)
        }

        fun longOrNull(name: String): Long? = read(name) { statement.getLong(it) }
        fun long(name: String): Long = longOrNull(name) ?: 0
        fun boolean(name: String): Boolean = long(name) != 0L
        fun double(name: String): Double = read(name) { statement.getDouble(it) } ?: 0.0
        fun textOrNull(name: String): String? = read(name) { statement.getText(it) }
        fun text(name: String): String = textOrNull(name).orEmpty()
        fun blobOrNull(name: String): ByteArray? = read(name) { statement.getBlob(it) }
        fun list(name: String): List<String> = decodeList(text(name))
    }

    private companion object {
        // The old app's StringListColumnAdapter
        fun decodeList(value: String): List<String> = if (value.isEmpty()) emptyList() else value.split(", ")

        // The old app's BlacklistColumnAdapter: a JSON array, or in older rows the plain list
        fun decodeBlacklist(value: String): List<String> {
            if (!value.startsWith('[')) return decodeList(value)
            return try {
                Json.parseToJsonElement(value).jsonArray.map { it.jsonPrimitive.content }
            } catch (_: IllegalArgumentException) {
                decodeList(value)
            }
        }
    }
}
// AK <--
