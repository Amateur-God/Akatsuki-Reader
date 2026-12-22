package eu.kanade.tachiyomi.akatsuki.extension

import android.content.Context
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.library.MetadataUpdateJob
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.identityKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.time.Duration.Companion.seconds

// AK -->
/** An extension that would bring back sources a restored backup's entries use. */
@Serializable
data class PendingExtension(
    /** Package and signing key ([Extension.identityKey]): another store's build of the same package is another one. */
    val identityKey: String,
    val name: String,
    val storeName: String,
    /** How many of the library's entries are on its sources. */
    val entryCount: Int,
)

/** What a restore left to install: the extensions to offer, and the sources no store has an extension for. */
@Serializable
data class PendingExtensionInstalls(
    val extensions: List<PendingExtension> = emptyList(),
    val unmatchedSources: List<String> = emptyList(),
    /** The backup came from the old app: covers its server had are fetched once the extensions are in. */
    val fromOldApp: Boolean = false,
) {
    fun without(installedKeys: Set<String>) =
        copy(extensions = extensions.filterNot { it.identityKey in installedKeys })
}

/**
 * Finds the extensions a restored backup needs. Neither backup format lists installed extensions, so they are found
 * through the sources the backup's library uses: each source id the extension stores list ([Extension.Available.sources]).
 */
object RestoredExtensionMatcher {

    /**
     * The sources the library in [entries] uses, with how many entries are on each. A backup also holds entries that
     * were read but are not in the library, such as those migrated away from, often on sources that no longer exist:
     * they only count where a merged library entry is made of them.
     */
    fun libraryEntriesPerSource(entries: List<BackupManga>): Map<Long, Int> =
        entries
            .filter { it.favorite }
            .flatMap { entry ->
                listOf(entry.source to entry.url) + entry.mergedMangaReferences.map { it.mangaSourceId to it.mangaUrl }
            }
            .distinct()
            .groupingBy { (source, _) -> source }
            .eachCount()

    data class Match(val extensions: List<PendingExtension>, val unmatchedSourceIds: Set<Long>)

    /**
     * @param entriesPerSource source ids the library uses, with how many entries are on each.
     * @param available the extensions the stores list.
     * @param installedSourceIds sources this app has now: installed extensions and built-in sources.
     * @param ignoredSourceIds sources no extension can bring back (the local source, merged entries and the like).
     */
    fun match(
        entriesPerSource: Map<Long, Int>,
        available: List<Extension.Available>,
        installedSourceIds: Set<Long>,
        ignoredSourceIds: Set<Long> = emptySet(),
    ): Match {
        // When stores list the same source, the same pick each time: by store, then package
        val bySource = HashMap<Long, Extension.Available>()
        available.sortedWith(compareBy({ it.storeName }, { it.pkgName })).forEach { extension ->
            extension.sources.forEach { bySource.putIfAbsent(it.id, extension) }
        }

        val missing = entriesPerSource.filterKeys { it !in installedSourceIds && it !in ignoredSourceIds }
        val entriesPerExtension = LinkedHashMap<Extension.Available, Int>()
        val unmatched = mutableSetOf<Long>()
        missing.forEach { (sourceId, entries) ->
            val extension = bySource[sourceId]
            if (extension == null) {
                unmatched += sourceId
            } else {
                entriesPerExtension[extension] = (entriesPerExtension[extension] ?: 0) + entries
            }
        }
        val extensions = entriesPerExtension
            .map { (extension, entries) ->
                PendingExtension(extension.identityKey, extension.name, extension.storeName, entries)
            }
            .sortedWith(compareByDescending<PendingExtension> { it.entryCount }.thenBy { it.name })
        return Match(extensions, unmatched)
    }
}

/** Keeps a restore's [PendingExtensionInstalls] until the user installs them or dismisses the list. */
class PendingExtensionInstallsStore(private val context: Context) {

    private val file = File(context.filesDir, "akatsuki/pending_extension_installs.json")
    private val json = Json { ignoreUnknownKeys = true }

    fun read(): PendingExtensionInstalls? = try {
        file.takeIf { it.exists() }?.readText()?.let { json.decodeFromString(PendingExtensionInstalls.serializer(), it) }
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Could not read the extensions to install" }
        null
    }

    /** What is left to install now. Clears the list when that is nothing. */
    suspend fun readNotInstalled(extensionManager: ExtensionManager = Injekt.get()): PendingExtensionInstalls {
        val pending = read() ?: return PendingExtensionInstalls()
        // Installed extensions load in the background after the app starts
        withTimeoutOrNull(EXTENSIONS_TIMEOUT) { extensionManager.isInitialized.first { it } }
        val installedKeys = extensionManager.installedExtensions.mapTo(HashSet()) { it.identityKey }
        val left = pending.without(installedKeys)
        if (left.extensions.isEmpty()) {
            clear()
            // Installed outside our screen, which would have done this
            if (pending.fromOldApp && pending.extensions.isNotEmpty()) MetadataUpdateJob.fetchMissingCovers(context)
        }
        return left
    }

    fun write(pending: PendingExtensionInstalls) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(PendingExtensionInstalls.serializer(), pending))
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    fun clear() {
        file.delete()
    }

    private companion object {
        val EXTENSIONS_TIMEOUT = 30.seconds
    }
}
// AK <--
