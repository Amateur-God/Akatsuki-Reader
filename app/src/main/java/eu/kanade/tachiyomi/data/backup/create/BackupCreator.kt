package eu.kanade.tachiyomi.data.backup.create

import android.content.Context
import android.net.Uri
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.backup.BackupFileValidator
import eu.kanade.tachiyomi.data.backup.create.creators.CategoriesBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.ExtensionStoresBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.FeedBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.MangaBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.PreferenceBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.SavedSearchBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.SeriesGroupsBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.SourcesBackupCreator
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSeriesGroup
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import mihon.app.di.globalAppGraph
import okio.buffer
import okio.gzip
import okio.sink
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.backup.service.BackupPreferences
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.manga.interactor.GetFavorites
import tachiyomi.domain.manga.interactor.GetMergedManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.i18n.MR
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale

class BackupCreator(
    private val context: Context,
    private val isAutoBackup: Boolean,

    private val parser: ProtoBuf = globalAppGraph.protoBuf,
    private val getFavorites: GetFavorites = globalAppGraph.getFavorites,
    private val backupPreferences: BackupPreferences = globalAppGraph.backupPreferences,
    private val mangaRepository: MangaRepository = globalAppGraph.mangaRepository,
    // KMK -->
    private val getCategories: GetCategories = globalAppGraph.getCategories,
    // KMK <--

    private val categoriesBackupCreator: CategoriesBackupCreator = CategoriesBackupCreator(),
    private val mangaBackupCreator: MangaBackupCreator = MangaBackupCreator(),
    private val preferenceBackupCreator: PreferenceBackupCreator = PreferenceBackupCreator(),
    private val extensionStoresBackupCreator: ExtensionStoresBackupCreator = ExtensionStoresBackupCreator(),
    private val sourcesBackupCreator: SourcesBackupCreator = SourcesBackupCreator(),
    // KMK -->
    private val feedBackupCreator: FeedBackupCreator = FeedBackupCreator(),
    // KMK <--
    private val seriesGroupsBackupCreator: SeriesGroupsBackupCreator = SeriesGroupsBackupCreator(),
    // SY -->
    private val savedSearchBackupCreator: SavedSearchBackupCreator = SavedSearchBackupCreator(),
    private val getMergedManga: GetMergedManga = globalAppGraph.getMergedManga,
    // SY <--
) {

    suspend fun backup(uri: Uri, options: BackupOptions): String {
        var file: UniFile? = null
        try {
            file = if (isAutoBackup) {
                // Get dir of file and create
                val dir = UniFile.fromUri(context, uri)

                // Delete older backups
                dir?.listFiles { _, filename -> FILENAME_REGEX.matches(filename) }
                    .orEmpty()
                    .sortedByDescending { it.name }
                    .drop(MAX_AUTO_BACKUPS - 1)
                    .forEach { it.delete() }

                // Create new file to place backup
                dir?.createFile(getFilename())
            } else {
                UniFile.fromUri(context, uri)
            }

            if (file == null || !file.isFile) {
                throw IllegalStateException(context.stringResource(MR.strings.create_backup_file_error))
            }

            val nonFavoriteManga = if (options.readEntries) mangaRepository.getReadMangaNotInLibrary() else emptyList()
            // SY -->
            val mergedManga = getMergedManga.await()
            // SY <--
            // KMK -->
            val includedCategoryIds = options.includedCategoryIds
            val allManga = getFavorites.await() + nonFavoriteManga /* SY --> */ + mergedManga /* SY <-- */
            val mangaToBackup = if (includedCategoryIds == null) {
                allManga
            } else {
                allManga.filter { manga ->
                    val categoryIds = getCategories.await(manga.id).map { it.id }.toSet()
                    categoryIds.isEmpty() || categoryIds.intersect(includedCategoryIds).isNotEmpty()
                }
            }
            // KMK <--

            // The sources come from the entries that are written, and they are field 101 - after
            // the entries - so collecting them up front from the same library list gives the same
            // answer as reading them off the finished entries, without holding the finished
            // entries to do it (#129).
            val backupSources =
                if (options.libraryEntries) sourcesBackupCreator.fromLibrary(mangaToBackup) else emptyList()
            val backupWithoutManga = Backup(
                backupManga = emptyList(),
                backupCategories = backupCategories(options),
                backupSources = backupSources,
                backupPreferences = backupAppPreferences(options),
                backupExtensionStores = backupExtensionStores(options),
                backupSourcePreferences = backupSourcePreferences(options),

                // SY -->
                backupSavedSearches = backupSavedSearches(options),
                // SY <--

                // KMK -->
                backupFeeds = backupFeeds(options),
                // KMK <--
                backupSeriesGroups = backupSeriesGroups(mangaToBackup, options),
            )

            var bytesWritten = 0L
            file.openOutputStream()
                .also {
                    // Force overwrite old file, including providers that opened in append mode.
                    (it as? FileOutputStream)?.channel?.apply {
                        truncate(0L)
                        position(0L)
                    }
                }
                .sink().gzip().buffer().use { compressed ->
                    val write = BackupStreamWrite(compressed)
                    // One entry at a time, encoded and written as it is produced, so the largest
                    // allocation the backup asks for is one entry rather than one array the size
                    // of the whole file. The byte stream is the same either way: the entries are
                    // the repeated records of field 1 and everything else follows them.
                    if (options.libraryEntries) {
                        mangaBackupCreator.writeEntries(mangaToBackup, options) { entry ->
                            bytesWritten += write.writeEntry(
                                parser.encodeToByteArray(BackupManga.serializer(), entry),
                            )
                        }
                    }
                    bytesWritten += write.writeRest(
                        parser.encodeToByteArray(Backup.serializer(), backupWithoutManga),
                    )
                }
            // Every field of the message encoded to nothing. This is the emptiness the whole
            // message used to refuse before it wrote anything; checked here because only now is
            // the encoding known, and the incomplete output is removed either way.
            if (bytesWritten == 0L) {
                throw IllegalStateException(context.stringResource(MR.strings.empty_backup_error))
            }
            if (file.length() == 0L) {
                throw IOException("Backup output is empty; no backup was created")
            }
            val fileUri = file.uri

            // Make sure it's a valid backup file
            BackupFileValidator(context).validate(fileUri)

            if (isAutoBackup) {
                backupPreferences.lastAutoBackupTimestamp().set(Instant.now().toEpochMilli())
            }

            return fileUri.toString()
        } catch (e: OutOfMemoryError) {
            // The one failure this path is likely to meet on a large library with custom covers.
            // Report it through the same route as any other failure so the half-written output
            // is removed; leaving it behind is the 0 KB backup this fix exists to prevent. Every
            // other error is left to propagate.
            logcat(LogPriority.ERROR, e)
            failIncompleteBackup(file, BackupFailurePolicy.reportedFailure(e))
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            failIncompleteBackup(file, e)
        }
    }

    suspend fun backupCategories(options: BackupOptions): List<BackupCategory> {
        if (!options.categories) return emptyList()

        val categories = categoriesBackupCreator()
        // KMK -->
        val includedCategoryIds = options.includedCategoryIds ?: return categories
        return categories.filter { it.id in includedCategoryIds }
        // KMK <--
    }

    suspend fun backupMangas(mangas: List<Manga>, options: BackupOptions): List<BackupManga> {
        if (!options.libraryEntries) return emptyList()

        return mangaBackupCreator(mangas, options)
    }

    fun backupSources(mangas: List<BackupManga>): List<BackupSource> {
        return sourcesBackupCreator(mangas)
    }

    internal fun backupAppPreferences(options: BackupOptions): List<BackupPreference> {
        if (!options.appSettings) return emptyList()

        return preferenceBackupCreator.createApp(includePrivatePreferences = options.privateSettings)
    }

    internal suspend fun backupExtensionStores(options: BackupOptions): List<BackupExtensionStore> {
        if (!options.extensionStores) return emptyList()

        return extensionStoresBackupCreator()
    }

    fun backupSourcePreferences(options: BackupOptions): List<BackupSourcePreferences> {
        if (!options.sourceSettings) return emptyList()

        return preferenceBackupCreator.createSource(includePrivatePreferences = options.privateSettings)
    }

    // SY -->
    suspend fun backupSavedSearches(options: BackupOptions): List<BackupSavedSearch> {
        if (!options.savedSearchesFeeds) return emptyList()

        return savedSearchBackupCreator()
    }
    // SY <--

    // KMK -->
    /**
     * Backup global Popular/Latest feeds
     */
    suspend fun backupFeeds(options: BackupOptions): List<BackupFeed> {
        if (!options.savedSearchesFeeds) return emptyList()

        return feedBackupCreator()
    }
    // KMK <--

    suspend fun backupSeriesGroups(mangas: List<Manga>, options: BackupOptions): List<BackupSeriesGroup> {
        if (!options.libraryEntries) return emptyList()

        return seriesGroupsBackupCreator(mangas, options)
    }

    /**
     * Remove the half-written output, if there is one, and report [reported] to the caller.
     *
     * Never returns - the caller asked for a failure and this hands it one. If the output cannot
     * be removed or checked, the caller hears about that instead of the original failure, because
     * an incomplete file left on disk is the part the user cannot see. The three storage operations
     * are adapted to the file here and the decision is [removeIncompleteBackupOutput]'s, so it can
     * be asserted without a document provider.
     */
    private fun failIncompleteBackup(file: UniFile?, reported: Throwable): Nothing {
        val cleanup = file?.let { output ->
            removeIncompleteBackupOutput(
                delete = output::delete,
                exists = output::exists,
                location = { output.uri.toString() },
            )
        } ?: IncompleteOutputCleanup.Gone

        if (cleanup is IncompleteOutputCleanup.StillPresent) {
            logcat(LogPriority.ERROR) { "Incomplete backup output was not removed: ${cleanup.reason}" }
        }

        throw incompleteOutputFailure(cleanup, reported)
    }

    companion object {
        private const val MAX_AUTO_BACKUPS: Int = 4
        private val FILENAME_REGEX = """${BuildConfig.APPLICATION_ID}_\d{4}-\d{2}-\d{2}_\d{2}-\d{2}.tachibk""".toRegex()

        fun getFilename(): String {
            val date = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.ENGLISH).format(Date())
            return "${BuildConfig.APPLICATION_ID}_$date.tachibk"
        }
    }
}
