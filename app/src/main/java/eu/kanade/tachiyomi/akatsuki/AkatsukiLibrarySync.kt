package eu.kanade.tachiyomi.akatsuki

import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import mihon.app.di.globalAppGraph
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Akatsuki: keeps the server library in step with the app library, one way (app → server).
 *
 * It watches the app library for manga from server sources instead of hooking each "add to library" button, so
 * every path that favourites a manga (browse, manga screen, bulk add, migration, import) is covered:
 * - a manga that enters the app library is added to the server library, where the server queues all of its
 *   chapters; a removal is mirrored when the setting is on;
 * - the manga's app categories are copied to the server by name (missing server categories are created);
 * - when the manga's read count changes, read state is copied chapter by chapter (matched on chapter URL).
 *
 * - chapters read on the server (web UI, another app) are marked read here, every few minutes while the app is open.
 *
 * Calls are idempotent, so the first emission after start re-sends library and categories harmlessly and repairs
 * anything missed while offline. Read state is only sent on change, so it never overwrites the server on start, and
 * a chapter is only marked unread on the server when it was marked unread here since the last sync.
 * A manga added while the app runs (for example moved from a restored backup) also sends the chapters it has
 * read, but never marks a server chapter unread.
 */
object AkatsukiLibrarySync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var pullJob: Job? = null

    /** When (epoch seconds) the last library snapshot was synced; app changes after it are not on the server yet. */
    @Volatile
    private var syncedAt = 0L

    private val PULL_INTERVAL = 10.minutes

    /**
     * Chapters to mark unread on the server: unread here, read there, and changed here since [since] (epoch seconds).
     * Older differences come from reads elsewhere, which must not be undone. Pure, so it is unit-tested.
     */
    internal fun chaptersToUnread(
        app: Map<String, Pair<Boolean, Long>>,
        serverRead: Map<String, Boolean>,
        since: Long,
    ): Set<String> = app.filter { (url, state) ->
        val (read, modifiedAt) = state
        !read && serverRead[url] == true && modifiedAt >= since
    }.keys

    /**
     * Chapters to mark read here: read on the server, unread here and not changed here since [since] (an unread mark
     * that is not on the server yet wins). Pure, so it is unit-tested.
     */
    internal fun chaptersToMarkRead(
        app: Map<String, Pair<Boolean, Long>>,
        serverRead: Set<String>,
        since: Long,
    ): Set<String> = app.filter { (url, state) ->
        val (read, modifiedAt) = state
        !read && url in serverRead && modifiedAt < since
    }.keys

    internal data class Key(val sourceId: Long, val url: String)

    internal data class Entry(val manga: Manga, val categories: Set<String>, val readCount: Long)

    /** What changed between two library snapshots. Pure, so it is unit-tested. */
    internal data class Diff(
        val added: List<Entry>,
        val removed: List<Entry>,
        val categoriesChanged: List<Entry>,
        val readChanged: List<Entry>,
        /** Added while running with chapters already read: their read chapters are sent too. */
        val addedWithReads: List<Entry> = emptyList(),
    )

    /**
     * @param pendingReads app manga ids whose read chapters must be sent even on the first snapshot (manga moved
     * from a restored backup; the list survives a restart, so a move interrupted by one still sends its reads).
     */
    internal fun diff(before: Map<Key, Entry>?, current: Map<Key, Entry>, pendingReads: Set<Long> = emptySet()): Diff {
        if (before == null) {
            return Diff(
                added = current.values.toList(),
                removed = emptyList(),
                categoriesChanged = emptyList(),
                readChanged = emptyList(),
                addedWithReads = current.values.filter { it.manga.id in pendingReads },
            )
        }
        val added = current.filterKeys { it !in before }.values.toList()
        val removed = before.filterKeys { it !in current }.values.toList()
        val kept = current.filterKeys { it in before }
        return Diff(
            added = added,
            removed = removed,
            categoriesChanged = kept.filter { (k, v) -> before.getValue(k).categories != v.categories }.values.toList(),
            readChanged = kept.filter { (k, v) -> before.getValue(k).readCount != v.readCount }.values.toList(),
            addedWithReads = added.filter { it.readCount > 0 } +
                kept.values.filter { it.manga.id in pendingReads },
        )
    }

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            var previous: Map<Key, Entry>? = null
            val remoteIds = AkatsukiSources.sources
                .map { list -> list.map { akatsukiSourceId(it.id) }.toSet() }
                .distinctUntilChanged()
            val categoryNames = globalAppGraph.getCategories.subscribe()
                .map { list -> list.associate { it.id to it.name } }
            combine(remoteIds, categoryNames, globalAppGraph.getLibraryManga.subscribe()) { ids, names, library ->
                if (ids.isEmpty() || !AkatsukiPreferences.isConfigured) {
                    emptyMap()
                } else {
                    library.filter { it.manga.source in ids }.associate { it.toEntry(names) }
                }
            }
                .distinctUntilChanged()
                .collectLatest { current ->
                    // Let bursts (bulk add, migration, reading) settle into one sync.
                    delay(3.seconds)
                    val before = previous
                    val change = diff(before, current, AkatsukiPreferences.pendingReadPush)
                    try {
                        // Reads first, so the server has them before the manga enters its library.
                        change.addedWithReads.forEach {
                            syncReadState(it.manga, onlyMarkRead = true)
                            AkatsukiPreferences.removePendingReadPush(it.manga.id)
                        }
                        setInLibrary(change.added, inLibrary = true)
                        if (AkatsukiPreferences.mirrorRemovals) setInLibrary(change.removed, inLibrary = false)
                        syncCategories(change.added + change.categoriesChanged)
                        val since = syncedAt
                        change.readChanged.forEach { syncReadState(it.manga, changedSince = since) }
                        previous = current
                        syncedAt = System.currentTimeMillis() / 1000
                    } catch (e: Exception) {
                        // Keep the old snapshot so the next change retries what failed.
                        logcat(throwable = e) { "Akatsuki: library sync failed" }
                    }
                }
        }
        if (pullJob?.isActive != true) {
            pullJob = scope.launch {
                while (true) {
                    // after the first snapshot, so local changes made before the app started are pushed first
                    if (syncedAt > 0 && AkatsukiPreferences.isConfigured &&
                        eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge.isAppInForeground()
                    ) {
                        try {
                            pullReadState()
                        } catch (e: Exception) {
                            logcat(throwable = e) { "Akatsuki: could not read the server's read chapters" }
                        }
                        delay(PULL_INTERVAL)
                    } else {
                        delay(30.seconds)
                    }
                }
            }
        }
    }

    /** Marks chapters read here that were read on the server. Never marks anything unread. */
    suspend fun pullReadState() {
        val byManga = HashMap<Pair<String, String>, MutableSet<String>>()
        var offset = 0
        while (true) {
            val data = AkatsukiClient.query(
                """
                query(${'$'}offset: Int!) {
                  chapters(filter: { isRead: { equalTo: true }, inLibrary: { equalTo: true } }, first: $PULL_PAGE, offset: ${'$'}offset) {
                    nodes { url manga { url sourceId } }
                    pageInfo { hasNextPage }
                  }
                }
                """.trimIndent(),
                buildJsonObject { put("offset", offset) },
            )
            val chapters = data["chapters"]?.jsonObject ?: break
            val nodes = chapters["nodes"]?.jsonArray.orEmpty()
            nodes.forEach { node ->
                val obj = node.jsonObject
                val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val manga = obj["manga"]?.jsonObject ?: return@forEach
                val mangaUrl = manga["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val sourceId = manga["sourceId"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                byManga.getOrPut(sourceId to mangaUrl) { HashSet() } += url
            }
            val hasNext = chapters["pageInfo"]?.jsonObject?.get("hasNextPage")?.jsonPrimitive?.booleanOrNull == true
            if (!hasNext || nodes.isEmpty()) break
            offset += nodes.size
        }

        val since = syncedAt
        var marked = 0
        for ((key, readUrls) in byManga) {
            val (sourceId, mangaUrl) = key
            val manga = globalAppGraph.getMangaByUrlAndSourceId.await(mangaUrl, akatsukiSourceId(sourceId)) ?: continue
            if (!manga.favorite) continue
            val chapters = globalAppGraph.getChaptersByMangaId.await(manga.id)
            val toRead = chaptersToMarkRead(
                chapters.associate { it.url to (it.read to it.lastModifiedAt) },
                readUrls,
                since,
            )
            if (toRead.isEmpty()) continue
            globalAppGraph.updateChapter.awaitAll(
                chapters.filter { it.url in toRead }
                    .map { tachiyomi.domain.chapter.model.ChapterUpdate(id = it.id, read = true) },
            )
            marked += toRead.size
        }
        if (marked > 0) logcat { "Akatsuki: marked $marked chapters read that were read on the server" }
    }

    private const val PULL_PAGE = 5000

    private fun LibraryManga.toEntry(names: Map<Long, String>): Pair<Key, Entry> =
        Key(manga.source, manga.url) to Entry(
            manga = manga,
            categories = categories.mapNotNull { names[it] }.toSet(),
            readCount = readCount,
        )

    private suspend fun serverId(manga: Manga): Int? {
        val source = globalAppGraph.sourceManager.get(manga.source) as? SuwayomiRemoteSource ?: return null
        return runCatching {
            source.serverMangaId(
                SManga.create().apply {
                    url = manga.url
                    title = manga.title
                },
            )
        }.onFailure { logcat(throwable = it) { "Akatsuki: could not resolve ${manga.title} on the server" } }
            .getOrNull()
    }

    private fun ids(list: List<Int>) = JsonArray(list.map { JsonPrimitive(it) })

    private suspend fun setInLibrary(entries: List<Entry>, inLibrary: Boolean) {
        if (entries.isEmpty()) return
        val ids = entries.mapNotNull { serverId(it.manga) }
        ids.chunked(100).forEach { chunk ->
            AkatsukiClient.query(
                """
                mutation(${'$'}input: UpdateMangasInput!) { updateMangas(input: ${'$'}input) { mangas { id } } }
                """.trimIndent(),
                buildJsonObject {
                    putJsonObject("input") {
                        put("ids", ids(chunk))
                        putJsonObject("patch") { put("inLibrary", inLibrary) }
                    }
                },
            )
        }
    }

    // ------------------------------------------------------------ categories

    /** Server category ids by name, creating the ones the server does not have yet. */
    private suspend fun serverCategories(names: Set<String>): Map<String, Int> {
        val data = AkatsukiClient.query("{ categories { nodes { id name } } }")
        val existing = data["categories"]?.jsonObject?.get("nodes")?.jsonArray.orEmpty().mapNotNull { node ->
            val obj = node.jsonObject
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            name to id
        }.toMap().toMutableMap()
        for (name in names) {
            if (name in existing || name.equals("Default", ignoreCase = true)) continue
            val created = AkatsukiClient.query(
                """
                mutation(${'$'}name: String!) { createCategory(input: { name: ${'$'}name }) { category { id } } }
                """.trimIndent(),
                buildJsonObject { put("name", name) },
            )
            created["createCategory"]?.jsonObject?.get("category")?.jsonObject?.get("id")?.jsonPrimitive?.intOrNull
                ?.let { existing[name] = it }
        }
        return existing
    }

    private suspend fun syncCategories(entries: List<Entry>) {
        if (entries.isEmpty()) return
        val byServerId = entries.mapNotNull { entry -> serverId(entry.manga)?.let { it to entry.categories } }
        if (byServerId.isEmpty()) return
        val serverIds = serverCategories(byServerId.flatMap { it.second }.toSet())
        // One request per distinct category set keeps a first full sync cheap.
        byServerId.groupBy({ it.second }, { it.first }).forEach { (names, mangaIds) ->
            // The server's "Default" category is implicit: a manga with no categories is in it.
            val categoryIds = names.filterNot { it.equals("Default", ignoreCase = true) }.mapNotNull { serverIds[it] }
            mangaIds.chunked(100).forEach { chunk ->
                AkatsukiClient.query(
                    """
                    mutation(${'$'}input: UpdateMangasCategoriesInput!) {
                      updateMangasCategories(input: ${'$'}input) { mangas { id } }
                    }
                    """.trimIndent(),
                    buildJsonObject {
                        putJsonObject("input") {
                            put("ids", ids(chunk))
                            putJsonObject("patch") {
                                put("clearCategories", true)
                                put("addToCategories", ids(categoryIds))
                            }
                        }
                    },
                )
            }
        }
    }

    // ------------------------------------------------------------ read progress

    private suspend fun syncReadState(manga: Manga, onlyMarkRead: Boolean = false, changedSince: Long = 0L) {
        val serverMangaId = serverId(manga) ?: return
        val appChapters = globalAppGraph.getChaptersByMangaId.await(manga.id)
            .associate { it.url to (it.read to it.lastModifiedAt) }
        val appRead = appChapters.mapValues { it.value.first }
        if (appRead.isEmpty()) return
        val data = AkatsukiClient.query(
            """
            query(${'$'}id: Int!) { chapters(condition: { mangaId: ${'$'}id }) { nodes { id url isRead } } }
            """.trimIndent(),
            buildJsonObject { put("id", serverMangaId) },
        )
        val toRead = mutableListOf<Int>()
        val serverIds = HashMap<String, Int>()
        val serverRead = HashMap<String, Boolean>()
        data["chapters"]?.jsonObject?.get("nodes")?.jsonArray.orEmpty().forEach { node ->
            val obj = node.jsonObject
            val id = obj["id"]?.jsonPrimitive?.intOrNull ?: return@forEach
            val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val isRead = obj["isRead"]?.jsonPrimitive?.booleanOrNull ?: false
            serverIds[url] = id
            serverRead[url] = isRead
            val read = appRead[url] ?: return@forEach
            if (read && !isRead) toRead += id
        }
        // Only unread marks made here since the last sync: older differences are reads made elsewhere.
        val toUnread = if (onlyMarkRead) {
            emptyList()
        } else {
            chaptersToUnread(appChapters, serverRead, changedSince).mapNotNull { serverIds[it] }
        }
        for ((list, read) in listOf(toRead to true, toUnread to false)) {
            list.chunked(200).forEach { chunk ->
                AkatsukiClient.query(
                    """
                    mutation(${'$'}input: UpdateChaptersInput!) { updateChapters(input: ${'$'}input) { chapters { id } } }
                    """.trimIndent(),
                    buildJsonObject {
                        putJsonObject("input") {
                            put("ids", ids(chunk))
                            putJsonObject("patch") { put("isRead", read) }
                        }
                    },
                )
            }
        }
    }
}
