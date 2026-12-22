package eu.kanade.tachiyomi.data.backup.restore

import android.content.Context
import android.net.Uri
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanBackup
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanBackupTransformer
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanImport
import eu.kanade.tachiyomi.akatsuki.backup.HyoukanSourceIds
import eu.kanade.tachiyomi.akatsuki.extension.PendingExtensionInstalls
import eu.kanade.tachiyomi.akatsuki.extension.PendingExtensionInstallsStore
import eu.kanade.tachiyomi.akatsuki.extension.RestoredExtensionMatcher
import eu.kanade.tachiyomi.akatsuki.upgrade.LegacyLibrary
import eu.kanade.tachiyomi.data.backup.BackupDecoder
import eu.kanade.tachiyomi.data.backup.BackupNotifier
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.restore.restorers.CategoriesRestorer
import eu.kanade.tachiyomi.data.backup.restore.restorers.ExtensionStoreRestorer
import eu.kanade.tachiyomi.data.backup.restore.restorers.FeedRestorer
import eu.kanade.tachiyomi.data.backup.restore.restorers.MangaRestorer
import eu.kanade.tachiyomi.data.backup.restore.restorers.PreferenceRestorer
import eu.kanade.tachiyomi.data.backup.restore.restorers.SavedSearchRestorer
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.library.MetadataUpdateJob
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.util.system.createFileInCacheDir
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

class BackupRestorer(
    private val context: Context,
    private val notifier: BackupNotifier,
    private val isSync: Boolean,

    private val categoriesRestorer: CategoriesRestorer = CategoriesRestorer(),
    private val preferenceRestorer: PreferenceRestorer = PreferenceRestorer(context),
    private val extensionStoreRestorer: ExtensionStoreRestorer = ExtensionStoreRestorer(),
    private val mangaRestorer: MangaRestorer = MangaRestorer(isSync),
    // SY -->
    private val savedSearchRestorer: SavedSearchRestorer = SavedSearchRestorer(),
    // SY <--
    // KMK -->
    private val feedRestorer: FeedRestorer = FeedRestorer(),
    // KMK <--
    // AK -->
    private val sourceManager: SourceManager = Injekt.get(),
    private val extensionManager: ExtensionManager = Injekt.get(),
    private val coverCache: CoverCache = Injekt.get(),
    private val getMangaByUrlAndSourceId: GetMangaByUrlAndSourceId = Injekt.get(),
    private val updateManga: UpdateManga = Injekt.get(),
    private val pendingExtensionInstalls: PendingExtensionInstallsStore = PendingExtensionInstallsStore(context),
    // AK <--
) {

    private var restoreAmount = 0
    private var restoreProgress = 0
    // AK --> Synchronized: the parts of a backup restore side by side
    private val errors = Collections.synchronizedList(mutableListOf<Pair<Date, String>>())
    // AK <--

    // AK -->
    /** What converting a backup from the previous Akatsuki app did, for the restore log. */
    private var importReport: List<String> = emptyList()

    /** Reports a setting that could not be restored. Only for the old app's data, which is deleted without errors. */
    private val onSettingError: (String) -> Unit = { message ->
        if (importReport.isNotEmpty()) errors.add(Date() to message)
    }

    /** Sources of the restored entries that no extension store has an extension for, for the restore log. */
    private var extensionReport: List<String> = emptyList()
    // AK <--

    /**
     * Mapping of source ID to source name from backup data
     */
    private var sourceMapping: Map<Long, String> = emptyMap()

    suspend fun restore(uri: Uri, options: RestoreOptions) {
        // AK -->
        restoreAndReport { restoreFromFile(uri, options) }
    }

    /**
     * Restores what installing over the previous Akatsuki app left behind, as a backup of that app would be.
     *
     * @param onConverted gets the converted backup before anything of it is restored.
     * @return the restore log: the import report, then the errors.
     */
    internal suspend fun restoreOldApp(
        library: LegacyLibrary,
        options: RestoreOptions,
        onConverted: suspend (Backup) -> Unit,
    ): OldAppRestoreResult {
        restoreAndReport {
            val import = convertOldApp(library.backup, library.extras, library.knownSourceIds, options)
            onConverted(import.backup)
            restoreBackup(import.backup, import, options)
        }
        return OldAppRestoreResult(importReport + extensionReport, errors.map { (_, message) -> message })
    }

    internal class OldAppRestoreResult(val report: List<String>, val errors: List<String>)

    private suspend fun restoreAndReport(restore: suspend () -> Unit) {
        // AK <--
        val startTime = System.currentTimeMillis()

        // AK -->
        restore()
        // AK <--

        val time = System.currentTimeMillis() - startTime

        val logFile = writeErrorLog()

        notifier.showRestoreComplete(
            time,
            errors.size,
            logFile.parent,
            logFile.name,
            isSync,
            // AK -->
            hasReport = importReport.isNotEmpty() || extensionReport.isNotEmpty(),
            // AK <--
        )
    }

    private suspend fun restoreFromFile(uri: Uri, options: RestoreOptions) {
        // AK -->
        val decoder = BackupDecoder(context)
        val bytes = decoder.readBytes(uri)
        val backup = decoder.decode(bytes)
        val oldAppImport = importFromOldApp(backup, decoder, bytes, options)
        restoreBackup(oldAppImport?.backup ?: backup, oldAppImport, options)
    }

    private suspend fun restoreBackup(backup: Backup, oldAppImport: HyoukanImport?, options: RestoreOptions) {
        // AK <--

        // Store source mapping for error messages
        val backupMaps = backup.backupSources
        sourceMapping = backupMaps.associate { it.sourceId to it.name }
            // AK --> A source whose extension is gone may have no name: its id shows instead
            .filterValues { it.isNotBlank() }
        // AK <--

        if (options.libraryEntries) {
            restoreAmount += backup.backupManga.size
        }
        if (options.categories) {
            restoreAmount += 1
        }
        // SY -->
        if (options.savedSearchesFeeds) {
            restoreAmount += 1
        }
        // SY <--
        if (options.appSettings) {
            restoreAmount += 1
        }
        if (options.extensionStores /* AK --> */ && oldAppImport == null /* AK <-- */) {
            restoreAmount += backup.backupExtensionStores.size
        }
        if (options.sourceSettings) {
            restoreAmount += 1
        }

        coroutineScope {
            if (options.categories) {
                restoreCategories(backup.backupCategories)
            }
            // SY -->
            if (options.savedSearchesFeeds) {
                restoreSavedSearches(
                    backup.backupSavedSearches,
                    // KMK -->
                    backup.backupFeeds,
                    // KMK <--
                )
            }
            // SY <--
            if (options.appSettings) {
                restoreAppPreferences(backup.backupPreferences, backup.backupCategories.takeIf { options.categories })
            }
            if (options.sourceSettings) {
                restoreSourcePreferences(backup.backupSourcePreferences)
            }
            if (options.libraryEntries) {
                // AK -->
                val mangaRestore =
                    // AK <--
                    restoreManga(backup.backupManga, if (options.categories) backup.backupCategories else emptyList())
                // AK -->
                oldAppImport?.customCovers?.takeIf { it.isNotEmpty() }?.let { covers ->
                    launch {
                        mangaRestore.join()
                        restoreCustomCovers(covers)
                    }
                }
                // AK <--
            }
            // AK: a backup from the old app had its stores restored before it was converted
            if (options.extensionStores /* AK --> */ && oldAppImport == null /* AK <-- */) {
                restoreExtensionStores(backup.backupExtensionStores)
            }

            // TODO: optionally trigger online library + tracker update
        }

        // AK -->
        if (options.libraryEntries && !isSync) {
            try {
                findExtensionsToInstall(backup)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errors.add(Date() to "Could not look up the extensions to install: ${e.message}")
            }
        }
        // AK <--
    }

    // AK -->
    /** Converts a backup from the previous Akatsuki app; null for any other backup. */
    private suspend fun importFromOldApp(
        backup: Backup,
        decoder: BackupDecoder,
        bytes: ByteArray,
        options: RestoreOptions,
    ): HyoukanImport? {
        if (isSync) return null
        val legacy = decoder.decodeHyoukan(bytes)
        if (!HyoukanBackupTransformer.isOldAppBackup(backup, legacy, installedSourceIds())) return null
        return convertOldApp(backup, legacy, emptySet(), options)
    }

    /**
     * Converts the old app's data ([HyoukanBackupTransformer]). Its extension stores are restored first, so the
     * sources of the extensions they list are known when the entries the old app moved to its server are moved back.
     */
    private suspend fun convertOldApp(
        backup: Backup,
        legacy: HyoukanBackup,
        knownSourceIds: Set<Long>,
        options: RestoreOptions,
    ): HyoukanImport {
        val availableSourceIds = if (options.extensionStores) {
            backup.backupExtensionStores.forEach {
                try {
                    extensionStoreRestorer(it)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errors.add(Date() to "Error adding extension store: ${it.name} : ${e.message}")
                }
            }
            // Best effort: without the network, only entries whose source is installed or named in the data move back
            findAvailableExtensions()
            extensionManager.availableExtensions.flatMap { extension -> extension.sources.map { it.id } }
        } else {
            emptyList()
        }
        return HyoukanBackupTransformer(installedSourceIds() + availableSourceIds + knownSourceIds)
            .convert(backup, legacy)
            .also { importReport = it.report.lines() }
    }

    private suspend fun installedSourceIds(): Set<Long> {
        // Extensions load in the background after the app starts
        withTimeoutOrNull(SOURCES_TIMEOUT) { sourceManager.isInitialized.first { it } }
        return sourceManager.getAll().mapTo(HashSet()) { it.id }
    }

    private suspend fun findAvailableExtensions() {
        withTimeoutOrNull(EXTENSION_STORES_TIMEOUT) { extensionManager.findAvailableExtensions() }
    }

    /**
     * Saves the extensions the restored library's sources come from, for the screen that installs them, and tells the
     * user. Runs after the restore, so the backup's extension stores are restored.
     */
    private suspend fun findExtensionsToInstall(backup: Backup) {
        val entriesPerSource = RestoredExtensionMatcher.libraryEntriesPerSource(backup.backupManga)
        // Waits for the installed extensions, so it comes first. Then those that were on the device already, whose
        // store this restore added.
        val installed = installedSourceIds() +
            extensionManager.loadNewlyTrusted().flatMap { it.sources }.map { it.id }
        val ignored = setOf(LocalSource.ID, MERGED_SOURCE_ID) +
            entriesPerSource.keys.filter(HyoukanSourceIds::isWithoutEquivalent)
        if (entriesPerSource.keys.all { it in installed || it in ignored }) {
            pendingExtensionInstalls.clear()
            fetchMissingCovers()
            return
        }

        findAvailableExtensions()
        val match = RestoredExtensionMatcher.match(
            entriesPerSource = entriesPerSource,
            available = extensionManager.availableExtensions,
            installedSourceIds = installed,
            ignoredSourceIds = ignored,
        )
        val unmatched = match.unmatchedSourceIds.map { sourceMapping[it] ?: it.toString() }.sorted()
        if (match.extensions.isEmpty() && unmatched.isEmpty()) {
            pendingExtensionInstalls.clear()
            return
        }
        pendingExtensionInstalls.write(PendingExtensionInstalls(match.extensions, unmatched, fromOldApp = importReport.isNotEmpty()))
        if (unmatched.isNotEmpty()) {
            extensionReport = listOf("Sources no extension store has an extension for:") + unmatched.map { "  $it" }
        }
        if (match.extensions.isNotEmpty()) {
            notifier.showExtensionsToInstall(match.extensions.size)
        }
        if (entriesPerSource.keys.any { it in installed }) fetchMissingCovers()
    }

    /**
     * The old app's server had some covers. This gets those of the extensions there are; RestoredExtensionsScreen
     * does the same after it installs more.
     */
    private fun fetchMissingCovers() {
        if (importReport.isNotEmpty()) MetadataUpdateJob.fetchMissingCovers(context)
    }

    /** Writes the old app's custom covers once their entries exist. */
    private suspend fun restoreCustomCovers(covers: Map<Pair<Long, String>, () -> InputStream>) {
        covers.forEach { (key, cover) ->
            val (source, url) = key
            try {
                val manga = getMangaByUrlAndSourceId.await(url, source) ?: return@forEach
                cover().use { coverCache.setCustomCoverToCache(manga, it) }
                updateManga.awaitUpdateCoverLastModified(manga.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val sourceName = sourceMapping[source] ?: source.toString()
                errors.add(Date() to "Custom cover [$sourceName]: ${e.message}")
            }
        }
    }
    // AK <--

    context(scope: CoroutineScope)
    private /* KMK --> */suspend /* KMK <-- */ fun restoreCategories(backupCategories: List<BackupCategory>) {
        scope.ensureActive()
        categoriesRestorer(backupCategories)

        restoreProgress += 1
        with(notifier) {
            showRestoreProgress(
                context.stringResource(MR.strings.categories),
                restoreProgress,
                restoreAmount,
                isSync,
            )
                // KMK -->
                .show(Notifications.ID_RESTORE_PROGRESS)
            // KMK <--
        }
    }

    // SY -->
    private fun CoroutineScope.restoreSavedSearches(
        backupSavedSearches: List<BackupSavedSearch>,
        // KMK -->
        backupFeeds: List<BackupFeed>,
        // KMK <--
    ) = launch {
        ensureActive()
        savedSearchRestorer.restoreSavedSearches(backupSavedSearches)
        // KMK -->
        feedRestorer.restoreFeeds(backupFeeds)
        // KMK <--

        restoreProgress += 1
        with(notifier) {
            showRestoreProgress(
                context.stringResource(KMR.strings.saved_searches_feeds),
                restoreProgress,
                restoreAmount,
                isSync,
            )
                // KMK -->
                .show(Notifications.ID_RESTORE_PROGRESS)
            // KMK <--
        }
    }
    // SY <--

    private fun CoroutineScope.restoreManga(
        backupMangas: List<BackupManga>,
        backupCategories: List<BackupCategory>,
    ) = launch {
        mangaRestorer.sortByNew(backupMangas)
            .forEach {
                ensureActive()

                try {
                    mangaRestorer.restore(it, backupCategories)
                } catch (e: Exception) {
                    val sourceName = sourceMapping[it.source] ?: it.source.toString()
                    errors.add(Date() to "${it.title} [$sourceName]: ${e.message}")
                }

                restoreProgress += 1
                with(notifier) {
                    showRestoreProgress(it.title, restoreProgress, restoreAmount, isSync)
                        // KMK -->
                        .show(Notifications.ID_RESTORE_PROGRESS)
                    // KMK <--
                }
            }
    }

    private fun CoroutineScope.restoreAppPreferences(
        preferences: List<BackupPreference>,
        categories: List<BackupCategory>?,
    ) = launch {
        ensureActive()
        preferenceRestorer.restoreApp(
            preferences,
            categories,
            // AK -->
            onSettingError,
            // AK <--
        )

        restoreProgress += 1
        with(notifier) {
            showRestoreProgress(
                context.stringResource(MR.strings.app_settings),
                restoreProgress,
                restoreAmount,
                isSync,
            )
                // KMK -->
                .show(Notifications.ID_RESTORE_PROGRESS)
            // KMK <--
        }
    }

    private fun CoroutineScope.restoreSourcePreferences(preferences: List<BackupSourcePreferences>) = launch {
        ensureActive()
        preferenceRestorer.restoreSource(preferences /* AK --> */, onSettingError /* AK <-- */)

        restoreProgress += 1
        with(notifier) {
            showRestoreProgress(
                context.stringResource(MR.strings.source_settings),
                restoreProgress,
                restoreAmount,
                isSync,
            )
                // KMK -->
                .show(Notifications.ID_RESTORE_PROGRESS)
            // KMK <--
        }
    }

    private fun CoroutineScope.restoreExtensionStores(
        backupExtensionStores: List<BackupExtensionStore>,
    ) = launch {
        backupExtensionStores
            .forEach {
                ensureActive()

                try {
                    extensionStoreRestorer(it)
                } catch (e: Exception) {
                    errors.add(Date() to "Error adding extension store: ${it.name} : ${e.message}")
                }

                restoreProgress += 1
                // KMK -->
                with(notifier) {
                    // KMK <--
                    showRestoreProgress(
                        context.stringResource(MR.strings.extensionStores),
                        restoreProgress,
                        restoreAmount,
                        isSync,
                    )
                        // KMK -->
                        .show(Notifications.ID_RESTORE_PROGRESS)
                    // KMK <--
                }
            }
    }

    private fun writeErrorLog(): File {
        try {
            // AK -->
            val reportLines = importReport + extensionReport
            // AK <--
            if (errors.isNotEmpty() /* AK --> */ || reportLines.isNotEmpty() /* AK <-- */) {
                val file = context.createFileInCacheDir("komikku_restore_error.txt")
                val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())

                file.bufferedWriter().use { out ->
                    // AK -->
                    reportLines.forEach { out.write("$it\n") }
                    if (reportLines.isNotEmpty() && errors.isNotEmpty()) out.write("\n")
                    // AK <--
                    errors.forEach { (date, message) ->
                        out.write("[${sdf.format(date)}] $message\n")
                    }
                }
                return file
            }
        } catch (_: Exception) {
            // Empty
        }
        return File("")
    }

    // AK -->
    private companion object {
        val SOURCES_TIMEOUT = 30.seconds
        val EXTENSION_STORES_TIMEOUT = 60.seconds
    }
    // AK <--
}
