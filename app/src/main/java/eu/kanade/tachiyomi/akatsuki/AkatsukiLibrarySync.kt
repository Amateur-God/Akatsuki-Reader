package eu.kanade.tachiyomi.akatsuki

import app.cash.sqldelight.Query
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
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
import mihon.domain.migration.models.MigrationFlag
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.LocalSource
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Akatsuki: keeps the app library and the server library in step, both ways, for manga from server sources.
 *
 * It watches the app library for manga from server sources instead of hooking each "add to library" button, so
 * every path that favourites a manga (browse, manga screen, bulk add, migration, import) is covered:
 * - a manga that enters the app library is added to the server library, where the server queues all of its
 *   chapters; a removal is mirrored when the setting is on;
 * - a manga added to or removed from the server library elsewhere (web UI, migration there) is added to or removed
 *   from the app library. A baseline of what both had at the last sync tells which side changed; until there is one,
 *   nothing is removed on either side;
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
    // background work, so the server puts what the user is waiting for first (see AkatsukiBackground)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + AkatsukiBackground)
    private var job: Job? = null
    private var pullJob: Job? = null

    /** When (epoch seconds) the last library snapshot was synced; app changes after it are not on the server yet. */
    @Volatile
    private var syncedAt = 0L

    private val PULL_INTERVAL = 10.minutes

    /** The shortest time between two reads of the library for the sync (see librarySnapshots). */
    private val SNAPSHOT_GAP = 5.seconds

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

    /** What of a library snapshot the sync acts on: membership, categories and read counts. */
    internal fun syncedView(entries: Map<Key, Entry>): Map<Key, Pair<Set<String>, Long>> =
        entries.mapValues { (_, entry) -> entry.categories to entry.readCount }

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

    /**
     * The library, read again after it changes, at most once every [SNAPSHOT_GAP]. Subscribing to the library query
     * itself re-ran its whole aggregation (chapter counts for every manga) on each chapter or reading-history write:
     * hundreds of times during a library update, and every few pages while reading, holding up the database for the
     * screens in use. Changes are only noted here, so nothing runs until the library is read.
     */
    private fun librarySnapshots(): Flow<List<LibraryManga>> = callbackFlow {
        val query = globalAppGraph.database.libraryViewQueries.libraryCount()
        val listener = Query.Listener { trySend(Unit) }
        query.addListener(listener)
        send(Unit)
        awaitClose { query.removeListener(listener) }
    }
        .conflate()
        .transform {
            emit(globalAppGraph.getLibraryManga.await())
            delay(SNAPSHOT_GAP)
        }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            var previous: Map<Key, Entry>? = null
            val remoteIds = AkatsukiSources.sources
                .map { list -> list.map { akatsukiSourceId(it.id) }.toSet() }
                .distinctUntilChanged()
            val categoryNames = globalAppGraph.getCategories.subscribe()
                .map { list -> list.associate { it.id to it.name } }
            combine(remoteIds, categoryNames, librarySnapshots()) { ids, names, library ->
                // Without the server's sources (not set up, offline at start) there is nothing to compare: an empty
                // snapshot here would read as "everything was removed".
                if (ids.isEmpty() || !AkatsukiPreferences.isConfigured) {
                    null
                } else {
                    ids to library.filter { it.manga.source in ids }.associate { it.toEntry(names) }
                }
            }
                .filterNotNull()
                // A library update rewrites every manga row (new chapters, last update): that changes nothing the sync
                // looks at, and re-reading the server's whole library for it every few seconds slowed everything down.
                .distinctUntilChanged { old, new -> old.first == new.first && syncedView(old.second) == syncedView(new.second) }
                // Let bursts (bulk add, migration, reading) settle into one sync.
                .debounce(3.seconds)
                // A sync runs to the end: its own changes (moving entries across) make new snapshots, and restarting
                // it for each one, re-reading both libraries every time, is what made a migration crawl. The newest
                // snapshot waits and goes next.
                .conflate()
                .collect { (ids, current) ->
                    val before = previous
                    val change = diff(before, current, AkatsukiPreferences.pendingReadPush)
                    try {
                        // Reads first, so the server has them before the manga enters its library.
                        change.addedWithReads.forEach {
                            syncReadState(it.manga, onlyMarkRead = true)
                            AkatsukiPreferences.removePendingReadPush(it.manga.id)
                        }
                        reconcileLibrary(ids)
                        // entries pulled from the server already have the server's categories
                        syncCategories((change.added + change.categoriesChanged).filter { it.manga.key() !in pulledFromServer })
                        pulledFromServer.removeAll(change.added.map { it.manga.key() }.toSet())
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
        AkatsukiMigrationFeed.start(scope)
        if (pullJob?.isActive != true) {
            pullJob = scope.launch {
                while (true) {
                    // after the first snapshot, so local changes made before the app started are pushed first
                    if (syncedAt > 0 && AkatsukiPreferences.isConfigured &&
                        eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge.isAppInForeground()
                    ) {
                        try {
                            applyServerMigrations()
                        } catch (e: Exception) {
                            logcat(throwable = e) { "Akatsuki: could not read the server's migrations" }
                        }
                        try {
                            reconcileNow()
                        } catch (e: Exception) {
                            logcat(throwable = e) { "Akatsuki: could not read the server's library" }
                        }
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

    // ------------------------------------------------------------ library membership

    /** What one library sync does. */
    internal data class Reconcile(
        val addToServer: Set<Key>,
        val removeFromServer: Set<Key>,
        val addToApp: Set<Key>,
        val removeFromApp: Set<Key>,
        /** The baseline once all of it is done. */
        val baseline: Set<Key>,
    )

    /**
     * Decides library membership from the [app] and [server] libraries (server sources only) and the [baseline]
     * both had at the last sync. Without a baseline nothing is removed: the two libraries are merged. Pure, so it is
     * unit-tested.
     */
    internal fun reconcile(app: Set<Key>, server: Set<Key>, baseline: Set<Key>?, mirrorRemovals: Boolean): Reconcile {
        val appOnly = app - server
        val serverOnly = server - app
        // An empty server library with app entries is a new or reset server, not "the server removed everything".
        if (baseline == null || (server.isEmpty() && app.isNotEmpty())) {
            return Reconcile(
                addToServer = appOnly,
                removeFromServer = emptySet(),
                addToApp = serverOnly,
                removeFromApp = emptySet(),
                baseline = app + server,
            )
        }
        val removedInApp = serverOnly intersect baseline
        val removeFromServer = if (mirrorRemovals) removedInApp else emptySet()
        val addToServer = appOnly - baseline
        val addToApp = serverOnly - baseline
        return Reconcile(
            addToServer = addToServer,
            removeFromServer = removeFromServer,
            addToApp = addToApp,
            removeFromApp = appOnly intersect baseline,
            // a removal not mirrored stays in the baseline, so it is not taken for a server addition next time
            baseline = (app intersect server) + addToServer + addToApp + (removedInApp - removeFromServer),
        )
    }

    /**
     * The [plan]'s baseline, given which server changes went through ([pushed], [removed]). An addition the server
     * could not take stays out of it, so it is tried again rather than taken for a removal on the server; a removal it
     * could not take stays in it, so the entry is not pulled back into the app.
     */
    internal fun settledBaseline(plan: Reconcile, pushed: Set<Key>, removed: Set<Key>): Set<Key> =
        plan.baseline - (plan.addToServer - pushed) + (plan.removeFromServer - removed)

    /** A series title reduced to letters and digits, for finding the same series on another source. */
    internal fun titleKey(title: String): String = title.lowercase().filter { it.isLetterOrDigit() }

    /** A manga the app knows, as far as matching the same series across sources goes. */
    internal data class Candidate(
        val id: Long,
        val title: String,
        /** On one of the server's sources. */
        val onServerSource: Boolean,
        /** No reading history and no category of its own. */
        val empty: Boolean,
        /** When it entered the library, in epoch milliseconds. */
        val addedAt: Long = 0,
        /** In the library; otherwise an entry removed from it that still has chapters read. */
        val inLibrary: Boolean = true,
        /** When it was last read, in epoch milliseconds; 0 for never. */
        val lastRead: Long = 0,
        /** No reading history (it may have a category: the user can file a copy before it is repaired). */
        val noHistory: Boolean = empty,
    )

    /**
     * The one library entry (other than [targetId]) that is the series titled [title], or null when there is none or
     * more than one. Pure, so it is unit-tested.
     */
    internal fun twinOf(candidates: List<Candidate>, title: String, targetId: Long): Candidate? {
        val key = titleKey(title).ifEmpty { return null }
        return candidates.filter { it.id != targetId && titleKey(it.title) == key }.singleOrNull()
    }

    /**
     * The entry that [removed] (titled [title], dropped from the server's library) moves onto: the one empty copy of
     * the same series on a server source, added to the library after it. A WebUI migration adds the new entry to the
     * server's library before it drops the old one, so a sync that runs in between pulls the new one in as an empty
     * copy; the old one, with the history and categories, is then dropped. Null when there is no such copy. Pure, so it
     * is unit-tested.
     */
    internal fun migrationTarget(candidates: List<Candidate>, title: String, removed: Candidate): Candidate? =
        twinOf(candidates.filter { it.inLibrary }, title, removed.id)
            ?.takeIf { it.onServerSource && it.noHistory && it.addedAt >= removed.addedAt }

    /**
     * Pairs (from, to) of entries to merge: an empty copy on a server source, added to the library since [since],
     * and the entry of the same series that holds the reading history or categories. That is the one such entry in
     * the library or, failing that, the entry removed from the library that was read most recently (an old source's
     * entry, removed after a migration). Anything less clear-cut is left alone. Pure, so it is unit-tested.
     */
    internal fun repairPairs(candidates: List<Candidate>, since: Long = 0): List<Pair<Long, Long>> =
        candidates.groupBy { titleKey(it.title) }
            .filterKeys { it.isNotEmpty() }
            .values
            .mapNotNull { group ->
                val copy = group.singleOrNull { it.inLibrary && it.onServerSource && it.noHistory && it.addedAt >= since }
                    ?: return@mapNotNull null
                val others = group.filter { it !== copy && !it.empty }
                val inLibrary = others.filter { it.inLibrary }
                val original = when {
                    inLibrary.size == 1 -> inLibrary.single()
                    inLibrary.isNotEmpty() -> null
                    else -> others.maxByOrNull { it.lastRead }
                        ?.takeIf { best -> others.count { it.lastRead == best.lastRead } == 1 }
                }
                original?.let { it.id to copy.id }
            }

    private fun isMergeable(manga: Manga): Boolean =
        manga.source != LocalSource.ID &&
            manga.source != AKATSUKI_SERVER_SOURCE_ID &&
            !exh.source.isMergedSourceId(manga.source)

    /** The library, plus the entries removed from it that still have chapters read. */
    private suspend fun candidates(ids: Set<Long>): List<Candidate> {
        val library = globalAppGraph.getLibraryManga.await().filter { isMergeable(it.manga) }.map {
            Candidate(
                id = it.manga.id,
                title = it.manga.ogTitle,
                onServerSource = it.manga.source in ids,
                empty = it.lastRead == 0L && it.categories.all { category -> category == 0L },
                addedAt = it.manga.dateAdded,
                lastRead = it.lastRead,
                noHistory = it.lastRead == 0L,
            )
        }
        val inLibrary = library.mapTo(HashSet()) { it.id }
        val removed = globalAppGraph.getReadMangaNotInLibraryView.await()
            .filter { isMergeable(it.manga) && it.manga.id !in inLibrary }
            .map {
                Candidate(
                    id = it.manga.id,
                    title = it.manga.ogTitle,
                    onServerSource = it.manga.source in ids,
                    empty = it.lastRead == 0L && it.readCount == 0L,
                    inLibrary = false,
                    lastRead = it.lastRead,
                )
            }
        return library + removed
    }

    /** Moves [from] onto [to] with the app's migration: chapters read, history, categories and the rest go along. */
    private suspend fun merge(from: Manga, to: Manga, keepCategories: Boolean = false): Boolean = try {
        movingBySync += from.id
        // categories the user already gave [to] stay; the old entry's would replace them
        val flags = if (keepCategories) AkatsukiLibraryMove.flags - MigrationFlag.CATEGORY else AkatsukiLibraryMove.flags
        globalAppGraph.migrateMangaUseCase(from, to, replace = true, presetFlags = flags)
        // the migration can end without the target in the library; the caller then adds it as it is
        val ok = globalAppGraph.getManga.await(to.id)?.favorite == true
        // the moved reads go on to the server
        if (ok) AkatsukiPreferences.addPendingReadPush(listOf(to.id))
        ok
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        logcat(throwable = e) { "Akatsuki: could not merge ${from.title} into its server entry" }
        false
    } finally {
        movingBySync -= from.id
    }

    /** Entries the sync itself is moving; their migration came from the server, so it is not reported back. */
    private val movingBySync: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** A migration the server recorded: the series at [from] moved to [to]. */
    internal data class ServerMigration(val seq: Long, val from: Key, val to: Key)

    /**
     * The migrations to apply here: those whose old entry is in the app library and whose new entry is on one of the
     * server's sources [ids], one per old entry (the latest). Pure, so it is unit-tested.
     */
    internal fun migrationsToApply(events: List<ServerMigration>, app: Set<Key>, ids: Set<Long>): List<ServerMigration> {
        // the latest move of each entry; a series moved twice (A to B, then B to C) goes straight to where it ended
        val next = events.sortedBy { it.seq }.associateBy { it.from }
        return app.mapNotNull { start ->
            var step = next[start] ?: return@mapNotNull null
            val seen = hashSetOf(start)
            while (true) {
                if (!seen.add(step.to)) return@mapNotNull null // moved back where it was: nothing to do
                step = next[step.to]?.takeIf { it.seq > step.seq } ?: break
            }
            ServerMigration(step.seq, start, step.to).takeIf { it.to.sourceId in ids }
        }.sortedBy { it.seq }
    }

    /**
     * Moves app entries across for the migrations the server recorded since the last one applied here (in the web
     * UI, or in another app), the way the app's own migration does: reads, history and categories go along. Called as
     * soon as the server announces one, and on every library check in case an announcement was missed.
     */
    suspend fun applyServerMigrations() {
        if (!AkatsukiPreferences.isConfigured) return
        val ids = AkatsukiSources.sources.value.map { akatsukiSourceId(it.id) }.toSet()
        if (ids.isEmpty()) return
        reconcileLock.withLock {
            val after = AkatsukiPreferences.migrationSeq
            val data = AkatsukiClient.query(
                """
                query(${'$'}after: LongString) {
                  akatsukiMigrations(after: ${'$'}after) { seq fromSourceId fromUrl toSourceId toUrl }
                }
                """.trimIndent(),
                buildJsonObject { if (after != null) put("after", after.toString()) },
            )
            val events = data["akatsukiMigrations"]?.jsonArray.orEmpty().mapNotNull { node ->
                val obj = node.jsonObject
                ServerMigration(
                    seq = obj["seq"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null,
                    from = Key(
                        akatsukiSourceId(obj["fromSourceId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null),
                        obj["fromUrl"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                    ),
                    to = Key(
                        akatsukiSourceId(obj["toSourceId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null),
                        obj["toUrl"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                    ),
                )
            }
            if (events.isEmpty()) return@withLock
            val library = globalAppGraph.getLibraryManga.await().filter { it.manga.source in ids }
                .associateBy { it.manga.key() }
            var moved = 0
            for (event in migrationsToApply(events, library.keys, ids)) {
                val old = library[event.from]?.manga ?: continue
                val target = globalAppGraph.networkToLocalManga(
                    Manga.create().copy(
                        source = event.to.sourceId,
                        url = event.to.url,
                        ogTitle = old.ogTitle,
                        ogThumbnailUrl = old.ogThumbnailUrl,
                        initialized = false,
                    ),
                    updateInfo = false,
                )
                // categories the new entry already has here (it was in the library already) stay
                if (merge(old, target, keepCategories = library.containsKey(event.to))) moved++
            }
            // a move that failed (server offline) is retried with the next announcement or library check
            if (moved == migrationsToApply(events, library.keys, ids).size) {
                AkatsukiPreferences.migrationSeq = events.maxOf { it.seq }
            }
            if (moved > 0) logcat { "Akatsuki: moved $moved library entries for migrations made on the server" }
        }
    }

    /**
     * The app migrated [from] to [to]. When both are on the server's sources, the server is told straight away, so
     * it takes the old entry out of its library and the web UI and other apps move theirs too.
     */
    fun onAppMigrated(from: Manga, to: Manga) {
        if (from.id in movingBySync || !AkatsukiPreferences.isConfigured) return
        val ids = AkatsukiSources.sources.value.map { akatsukiSourceId(it.id) }.toSet()
        if (from.source !in ids || to.source !in ids) return
        scope.launch {
            try {
                val rows = serverLibrary()[from.key()]?.ids.orEmpty()
                val fromIds = rows.ifEmpty { listOfNotNull(serverId(from)) }
                val toId = serverId(to) ?: return@launch
                if (fromIds.isEmpty()) return@launch
                // in the server's library first: the server downloads its chapters, and the old one leaves it
                setInLibrary(listOf(Entry(to, emptySet(), 0)), inLibrary = true)
                AkatsukiClient.query(
                    """
                    mutation(${'$'}from: [Int!]!, ${'$'}to: Int!) {
                      akatsukiRecordMigration(fromMangaIds: ${'$'}from, toMangaId: ${'$'}to) { seq }
                    }
                    """.trimIndent(),
                    buildJsonObject {
                        put("from", ids(fromIds))
                        put("to", toId)
                    },
                )
                removeFromServer(mapOf(from.key() to rows))
                logcat { "Akatsuki: told the server about the migration of ${from.title}" }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                // the library sync still adds the new entry; the old one then follows the removal setting
                logcat(throwable = e) { "Akatsuki: could not tell the server about the migration of ${from.title}" }
            }
        }
    }

    /**
     * Once: the first two-way sync (v2.0.7.3) added server entries to the app as empty copies, even where the app
     * had the series on another source: a WebUI migration whose old entry was then removed from the app, or an app
     * extension. This merges each original into its copy, so its history and categories come back.
     */
    private suspend fun repairDuplicates(ids: Set<Long>) {
        if (AkatsukiPreferences.duplicateRepairDone) return
        // only copies the first two-way sync can have made: it shipped in v2.0.7.3
        val candidates = candidates(ids)
        val pairs = repairPairs(candidates, since = TWO_WAY_SYNC_RELEASED)
        val filed = candidates.filter { it.inLibrary && !it.empty }.mapTo(HashSet()) { it.id }
        var merged = 0
        for ((fromId, toId) in pairs) {
            val from = globalAppGraph.getManga.await(fromId) ?: continue
            val to = globalAppGraph.getManga.await(toId) ?: continue
            if (merge(from, to, keepCategories = toId in filed)) merged++
        }
        if (pairs.isNotEmpty()) logcat { "Akatsuki: merged $merged of ${pairs.size} duplicate library entries" }
        // an offline server fails the merges; try again next time rather than give up
        if (merged == pairs.size) AkatsukiPreferences.duplicateRepairDone = true
    }

    /** 2026-12-12T20:46:05Z, when v2.0.7.3 was published. */
    private const val TWO_WAY_SYNC_RELEASED = 1_797_108_365_000L

    /** A series in the server's library; [ids] are its server rows (more than one when the server has duplicates). */
    private data class ServerEntry(
        val title: String,
        val thumbnailUrl: String?,
        val categories: Set<String>,
        val ids: List<Int> = emptyList(),
    )

    private val reconcileLock = kotlinx.coroutines.sync.Mutex()

    /** Entries added to the app from the server, until the library sync has seen them. */
    private val pulledFromServer: MutableSet<Key> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun Manga.key() = Key(source, url)

    private fun Key.encode() = "$sourceId\t$url"

    private fun decodeKey(value: String): Key? {
        val sourceId = value.substringBefore('\t').toLongOrNull() ?: return null
        return Key(sourceId, value.substringAfter('\t'))
    }

    /** The server's library, server sources only, by app key. */
    private suspend fun serverLibrary(): Map<Key, ServerEntry> {
        val result = HashMap<Key, ServerEntry>()
        var offset = 0
        while (true) {
            val data = AkatsukiClient.query(
                """
                query(${'$'}offset: Int!) {
                  mangas(condition: { inLibrary: true }, first: $LIBRARY_PAGE, offset: ${'$'}offset) {
                    nodes { id url title thumbnailUrl sourceId categories { nodes { name } } }
                    pageInfo { hasNextPage }
                  }
                }
                """.trimIndent(),
                buildJsonObject { put("offset", offset) },
            )
            val mangas = data["mangas"]?.jsonObject ?: error("the server sent no library")
            val nodes = mangas["nodes"]?.jsonArray.orEmpty()
            nodes.forEach { node ->
                val obj = node.jsonObject
                val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val sourceId = obj["sourceId"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val categories = obj["categories"]?.jsonObject?.get("nodes")?.jsonArray.orEmpty()
                    .mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull }.toSet()
                val id = obj["id"]?.jsonPrimitive?.intOrNull
                val key = Key(akatsukiSourceId(sourceId), url)
                val seen = result[key]
                result[key] = seen?.copy(ids = seen.ids + listOfNotNull(id)) ?: ServerEntry(
                    title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    thumbnailUrl = obj["thumbnailUrl"]?.jsonPrimitive?.contentOrNull?.let { AkatsukiClient.absolute(it) },
                    categories = categories,
                    ids = listOfNotNull(id),
                )
            }
            val hasNext = mangas["pageInfo"]?.jsonObject?.get("hasNextPage")?.jsonPrimitive?.booleanOrNull == true
            if (!hasNext || nodes.isEmpty()) break
            offset += nodes.size
        }
        return result
    }

    /** Reconciles with the app library as it is now (the periodic check, for changes made on the server). */
    private suspend fun reconcileNow() {
        val ids = AkatsukiSources.sources.value.map { akatsukiSourceId(it.id) }.toSet()
        if (ids.isEmpty() || !AkatsukiPreferences.isConfigured) return
        reconcileLibrary(ids)
    }

    private suspend fun appLibrary(ids: Set<Long>): Map<Key, Entry> {
        val names = globalAppGraph.getCategories.await().associate { it.id to it.name }
        return globalAppGraph.getLibraryManga.await()
            .filter { it.manga.source in ids }
            .associate { it.toEntry(names) }
    }

    /**
     * Brings library membership in step for the server sources [ids]. Both libraries are read under the lock, so one
     * sync never works from a snapshot taken before another one changed things.
     */
    private suspend fun reconcileLibrary(ids: Set<Long>) = reconcileLock.withLock {
        repairDuplicates(ids)
        val current = appLibrary(ids)
        val server = serverLibrary().filterKeys { it.sourceId in ids }
        val stored = AkatsukiPreferences.libraryBaseline?.mapNotNull { decodeKey(it) }?.toSet()
        // entries of sources the server doesn't list right now are left as they are
        val baseline = stored?.filter { it.sourceId in ids }?.toSet()
        val plan = reconcile(current.keys, server.keys, baseline, AkatsukiPreferences.mirrorRemovals)

        val pushed = setInLibrary(plan.addToServer.mapNotNull { current[it] }, inLibrary = true)
        // Removed by the rows the server listed: looking the manga up again could find another row of the same
        // series (the server can hold duplicates, a migration leaves them), take that for done, and the series came
        // back from the server's library on the next sync.
        val removed = removeFromServer(plan.removeFromServer.associateWith { server[it]?.ids.orEmpty() })
        val appCategories = if (plan.addToApp.isEmpty()) emptyMap() else globalAppGraph.getCategories.await().associate { it.name to it.id }
        val candidates = if (plan.addToApp.isEmpty() && plan.removeFromApp.isEmpty()) emptyList() else candidates(ids)
        // entries already moved onto their server entry above
        val movedAway = HashSet<Long>()
        for (key in plan.addToApp) {
            val entry = server[key] ?: continue
            val manga = globalAppGraph.networkToLocalManga(
                Manga.create().copy(
                    source = key.sourceId,
                    url = key.url,
                    ogTitle = entry.title,
                    ogThumbnailUrl = entry.thumbnailUrl,
                    initialized = false,
                ),
                updateInfo = false,
            )
            // The app has this series on another source (a WebUI migration, or an app extension): move that entry
            // across, so its history and categories come along, instead of adding an empty copy.
            // Only where that is clearly the same entry moving: the old one left the server (a migration), or it is
            // on an app extension. A series the server has on two sources stays as two entries.
            val twin = twinOf(candidates, entry.title, manga.id)
                ?.let { globalAppGraph.getManga.await(it.id) }
                ?.takeIf { it.key() in plan.removeFromApp || it.source !in ids }
            if (twin != null && merge(twin, manga)) {
                movedAway += twin.id
                continue
            }
            pulledFromServer += key
            globalAppGraph.updateManga.awaitUpdateFavorite(manga.id, true)
            val categoryIds = entry.categories.mapNotNull { appCategories[it] }
            if (categoryIds.isNotEmpty()) globalAppGraph.setMangaCategories.await(manga.id, categoryIds)
        }
        for (key in plan.removeFromApp) {
            val manga = current[key]?.manga?.takeIf { it.id !in movedAway } ?: continue
            // A WebUI migration a sync caught halfway: the new entry is already here as an empty copy. Move this one
            // onto it, so its history and categories are not dropped with it.
            val removed = candidates.firstOrNull { it.id == manga.id }
            val copy = removed
                ?.let { migrationTarget(candidates, manga.ogTitle, it) }
                ?.let { globalAppGraph.getManga.await(it.id) }
                ?.takeIf { it.key() in server }
            if (copy != null && merge(manga, copy, keepCategories = candidates.any { it.id == copy.id && !it.empty })) {
                logcat { "Akatsuki: moved ${manga.title} onto its migrated server entry" }
                continue
            }
            globalAppGraph.updateManga.awaitUpdateFavorite(manga.id, false)
        }
        AkatsukiPreferences.setLibraryBaseline(
            settledBaseline(plan, pushed, removed).plus(stored.orEmpty().filter { it.sourceId !in ids })
                .map { it.encode() }.toSet(),
        )
        if (plan.addToServer.size + plan.removeFromServer.size + plan.addToApp.size + plan.removeFromApp.size > 0) {
            logcat {
                "Akatsuki: library sync - to server +${plan.addToServer.size} -${plan.removeFromServer.size}, " +
                    "from server +${plan.addToApp.size} -${plan.removeFromApp.size}"
            }
        }
    }

    private const val LIBRARY_PAGE = 1000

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

    /** Takes the [rows] of each series out of the server's library; returns the series it took out. */
    private suspend fun removeFromServer(rows: Map<Key, List<Int>>): Set<Key> {
        val ids = rows.values.flatten().distinct()
        ids.chunked(100).forEach { chunk ->
            AkatsukiClient.query(
                """
                mutation(${'$'}input: UpdateMangasInput!) { updateMangas(input: ${'$'}input) { mangas { id } } }
                """.trimIndent(),
                buildJsonObject {
                    putJsonObject("input") {
                        put("ids", ids(chunk))
                        putJsonObject("patch") { put("inLibrary", false) }
                    }
                },
            )
        }
        return rows.filterValues { it.isNotEmpty() }.keys
    }

    /** Returns the keys of the [entries] the server knows (the ones it changed). */
    private suspend fun setInLibrary(entries: List<Entry>, inLibrary: Boolean): Set<Key> {
        if (entries.isEmpty()) return emptySet()
        val resolved = entries.mapNotNull { entry -> serverId(entry.manga)?.let { entry.manga.key() to it } }
        val ids = resolved.map { it.second }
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
        return resolved.map { it.first }.toSet()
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
