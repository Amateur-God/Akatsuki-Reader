package eu.kanade.tachiyomi.akatsuki

import exh.source.LEWD_SOURCE_SERIES
import exh.source.MERGED_SOURCE_ID
import exh.source.isMergedSourceId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mihon.app.di.globalAppGraph
import mihon.domain.migration.models.MigrationFlag
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.LocalSource
import kotlin.time.Duration.Companion.seconds

/**
 * Akatsuki: moves an app library onto the server, so a backup restored in the app ends up on the server without
 * copying the backup file to a computer.
 *
 * A restored backup leaves library entries pointing at extension source ids that this app does not have. For
 * those entries this:
 * 1. asks the server to install the extensions that provide their sources (a server source has the same id as
 *    the extension source it comes from);
 * 2. migrates each entry to the matching server source with the app's own migration, which copies read
 *    progress, history, categories, trackers, notes and custom covers;
 * 3. leaves the rest to [AkatsukiLibrarySync], which adds the moved entries to the server library (the server
 *    then downloads their chapters), copies their categories and marks their read chapters read on the server.
 */
object AkatsukiLibraryMove {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** Receives progress lines; set by the settings screen that is showing, on any thread. */
    @Volatile
    var onProgress: ((String) -> Unit)? = null

    @Volatile
    var lastStatus: String? = null
        private set

    val isRunning: Boolean get() = job?.isActive == true

    internal val flags = setOf(
        MigrationFlag.CHAPTER,
        MigrationFlag.CATEGORY,
        MigrationFlag.TRACK,
        MigrationFlag.CUSTOM_COVER,
        MigrationFlag.NOTES,
        MigrationFlag.EXTRA,
    )

    /** Whether a library entry from [sourceId] is one to move. Pure, so it is unit-tested. */
    internal fun isMovable(sourceId: Long, serverSourceIds: Set<Long>): Boolean =
        sourceId > 0 &&
            sourceId != LocalSource.ID &&
            // The app's built-in sources (merged, Komga, light novels; ids from 6900) are not extensions.
            // E-Hentai keeps its extension's ids, so it moves like any extension.
            sourceId !in LEWD_SOURCE_SERIES..LEWD_SOURCE_SERIES + 199 &&
            sourceId != AKATSUKI_SERVER_SOURCE_ID &&
            !isMergedSourceId(sourceId) &&
            sourceId !in serverSourceIds

    /** The library entries [start] would move. */
    suspend fun candidates(): List<Manga> {
        // Without the current server list an entry already on a server source would look movable.
        AkatsukiSources.refresh()
        val serverIds = AkatsukiSources.sources.value.map { akatsukiSourceId(it.id) }.toSet()
        return globalAppGraph.getFavorites.await().filter { isMovable(it.source, serverIds) }
    }

    fun start() {
        if (isRunning) return
        job = scope.launch {
            val result = runCatching { move() }
            val message = result.getOrElse {
                logcat(throwable = it) { "Akatsuki: moving the library failed" }
                "Moving the library stopped: ${it.message ?: it::class.simpleName}"
            }
            report(message)
        }
    }

    private fun report(message: String) {
        lastStatus = message
        onProgress?.invoke(message)
    }

    private suspend fun move(): String {
        val manga = candidates()
        if (manga.isEmpty()) return "Nothing to move: every library entry already uses a server source."

        val sourceIds = manga.map { it.source }.distinct()
        // A few per request: each install downloads and converts an extension on the server.
        val statuses = mutableMapOf<Long, String>()
        sourceIds.chunked(3).forEachIndexed { index, chunk ->
            report("Installing extensions on the server: ${minOf((index + 1) * 3, sourceIds.size)} of ${sourceIds.size} sources…")
            statuses += installExtensions(chunk)
        }
        AkatsukiSources.refresh()

        val sourceManager = globalAppGraph.sourceManager
        val ready = sourceIds.filter { statuses[it] == "AVAILABLE" || statuses[it] == "INSTALLED" }
        // The source manager rebuilds its map from the refreshed list in the background.
        for (attempt in 1..30) {
            if (ready.all { sourceManager.get(akatsukiSourceId(it.toString())) is SuwayomiRemoteSource }) break
            delay(1.seconds)
        }

        val moved = mutableListOf<String>()
        val failed = mutableListOf<String>()
        val reasons = mutableMapOf<String, Int>()
        val skipped = mutableListOf<String>()
        manga.forEachIndexed { index, current ->
            report("Moving ${index + 1} of ${manga.size}: ${current.title}")
            val target = akatsukiSourceId(current.source.toString())
            if (sourceManager.get(target) !is SuwayomiRemoteSource) {
                skipped += current.title
                return@forEachIndexed
            }
            moveOne(current, target)
                .onSuccess { movedTo ->
                    moved += current.title
                    AkatsukiPreferences.addPendingReadPush(listOf(movedTo))
                }
                .onFailure { error ->
                    failed += current.title
                    val reason = failureReason(error)
                    reasons[reason] = (reasons[reason] ?: 0) + 1
                }
        }

        val missingSources = sourceIds.filter { statuses[it] == "NOT_FOUND" || statuses[it] == null }
            .map { sourceManager.getOrStub(it).name }
        val merged = globalAppGraph.getFavorites.await().count { it.source == MERGED_SOURCE_ID }
        return buildString {
            append("Moved ${moved.size} of ${manga.size} to the server.")
            if (merged > 0) {
                append(
                    " $merged merged entries were left as they are: migrate the sources inside them by hand " +
                        "from each entry's merge settings.",
                )
            }
            if (skipped.isNotEmpty()) {
                append(" ${skipped.size} were left in the app because the server has no extension for them")
                if (missingSources.isNotEmpty()) append(" (${missingSources.joinToString()})")
                append(": add the extension repository that has them under Server extensions and run this again.")
            }
            if (failed.isNotEmpty()) {
                append(" ${failed.size} could not be moved: ${failed.take(5).joinToString()}")
                if (failed.size > 5) append(" and ${failed.size - 5} more")
                append(". Why: ")
                append(
                    reasons.entries.sortedByDescending { it.value }.take(3)
                        .joinToString("; ") { (reason, count) -> "$count × $reason" },
                )
                append(". Run this again to retry them.")
            }
        }
    }

    /** Server extension install result per app-side source id, as the server's status name. */
    private suspend fun installExtensions(sourceIds: List<Long>): Map<Long, String> {
        val data = AkatsukiClient.query(
            """
            mutation(${'$'}ids: [LongString!]!) {
              akatsukiInstallExtensionsForSources(sourceIds: ${'$'}ids) { sourceId status extensionName }
            }
            """.trimIndent(),
            buildJsonObject { put("ids", JsonArray(sourceIds.map { JsonPrimitive(it.toString()) })) },
        )
        return data["akatsukiInstallExtensionsForSources"]?.jsonArray.orEmpty().mapNotNull { node ->
            val obj = node.jsonObject
            val id = obj["sourceId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
            val status = obj["status"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            id to status
        }.toMap()
    }

    /** Moves [current] to [targetSource]; the result holds the moved entry's id, or why it failed. */
    private suspend fun moveOne(current: Manga, targetSource: Long): Result<Long> = try {
        val target = globalAppGraph.networkToLocalManga(
            Manga.create().copy(
                source = targetSource,
                url = current.url,
                ogTitle = current.ogTitle,
                ogThumbnailUrl = current.ogThumbnailUrl,
                initialized = false,
            ),
            updateInfo = false,
        )
        // The migration fetches details and chapters through the server, then copies everything across. It also
        // runs when the server entry is already in the library, so a duplicate left by an earlier run is merged.
        globalAppGraph.migrateMangaUseCase(current, target, replace = true, presetFlags = flags)
        if (globalAppGraph.getManga.await(target.id)?.favorite == true) {
            Result.success(target.id)
        } else {
            Result.failure(IllegalStateException("the server entry did not end up in the library"))
        }
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        logcat(throwable = e) { "Akatsuki: could not move ${current.title}" }
        Result.failure(e)
    }

    /** A short reason for the status line; the same cause from many entries reads as one. Pure, so it is unit-tested. */
    internal fun failureReason(error: Throwable): String {
        val root = generateSequence(error) { it.cause.takeIf { cause -> cause !== it } }.take(8).last()
        val message = (error.message?.takeIf { it.isNotBlank() } ?: root.message)
            ?.lineSequence()?.firstOrNull()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return error::class.simpleName ?: "unknown error"
        // Cloudflare checks carry the marker and the URL, which differ per entry only by path.
        if (message.contains("AKATSUKI_CF_CHALLENGE")) return "the source wants a Cloudflare check solved on the server"
        return message.take(120)
    }
}
