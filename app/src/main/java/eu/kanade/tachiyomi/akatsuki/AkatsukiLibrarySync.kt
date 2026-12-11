package eu.kanade.tachiyomi.akatsuki

import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import mihon.app.di.globalAppGraph
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Duration.Companion.seconds

/**
 * Akatsuki: keeps the server library in step with the app library.
 *
 * It watches the app's favourites from server sources instead of hooking each "add to library" button, so every
 * path that favourites a manga (browse, manga screen, bulk add, migration, import) is covered. A manga that enters
 * the app library is added to the server library, where the server queues all of its chapters; a removal is
 * mirrored when the setting is on. Calls are idempotent, so the first emission after start re-sends the library
 * harmlessly and repairs anything missed while offline.
 */
object AkatsukiLibrarySync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private data class Key(val sourceId: Long, val url: String)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            var previous: Map<Key, Manga>? = null
            AkatsukiSources.sources
                .map { list -> list.map { akatsukiSourceId(it.id) } }
                .distinctUntilChanged()
                .flatMapLatest { sourceIds ->
                    if (sourceIds.isEmpty() || !AkatsukiPreferences.isConfigured) {
                        flowOf(emptyList())
                    } else {
                        combine(sourceIds.map { globalAppGraph.getFavorites.subscribe(it) }) { lists ->
                            lists.flatMap { it }
                        }
                    }
                }
                .map { favourites -> favourites.associateBy { Key(it.source, it.url) } }
                .distinctUntilChanged { old, new -> old.keys == new.keys }
                .collectLatest { current ->
                    // Let bursts (bulk add, migration) settle into one sync.
                    delay(2.seconds)
                    val before = previous
                    val added = if (before == null) current.values else current.filterKeys { it !in before }.values
                    val removed = if (before == null) emptyList() else before.filterKeys { it !in current }.values
                    try {
                        sync(added.toList(), inLibrary = true)
                        if (AkatsukiPreferences.mirrorRemovals) sync(removed.toList(), inLibrary = false)
                        previous = current
                    } catch (e: Exception) {
                        // Keep the old snapshot so the next change retries what failed.
                        if (before == null) previous = null
                        logcat(throwable = e) { "Akatsuki: library sync failed" }
                    }
                }
        }
    }

    private suspend fun sync(mangas: List<Manga>, inLibrary: Boolean) {
        if (mangas.isEmpty()) return
        val sourceManager = globalAppGraph.sourceManager
        val ids = mangas.mapNotNull { manga ->
            val source = sourceManager.get(manga.source) as? SuwayomiRemoteSource ?: return@mapNotNull null
            runCatching {
                source.serverMangaId(
                    SManga.create().apply {
                        url = manga.url
                        title = manga.title
                    },
                )
            }.onFailure { logcat(throwable = it) { "Akatsuki: could not resolve ${manga.title} on the server" } }
                .getOrNull()
        }
        if (ids.isEmpty()) return
        ids.chunked(100).forEach { chunk ->
            AkatsukiClient.query(
                """
                mutation(${'$'}input: UpdateMangasInput!) { updateMangas(input: ${'$'}input) { mangas { id } } }
                """.trimIndent(),
                buildJsonObject {
                    putJsonObject("input") {
                        put("ids", JsonArray(chunk.map { JsonPrimitive(it) }))
                        putJsonObject("patch") { put("inLibrary", inLibrary) }
                    }
                },
            )
        }
    }
}
