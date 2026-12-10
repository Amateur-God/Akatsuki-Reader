package eu.kanade.tachiyomi.data.backup.create.creators

import eu.kanade.tachiyomi.data.backup.create.BACKUP_ENTRY_IN_FLIGHT
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.streamInInputOrder
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupFlatMetadata
import eu.kanade.tachiyomi.data.backup.models.BackupHistory
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.PageBookmarkBackupMapping
import eu.kanade.tachiyomi.data.backup.models.backupChapterMapper
import eu.kanade.tachiyomi.data.backup.models.backupMergedMangaReferenceMapper
import eu.kanade.tachiyomi.data.backup.models.backupTrackMapper
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.source.online.MetadataSource
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import exh.source.getMainSource
import exh.source.isMergedSourceId
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import mihon.app.di.globalAppGraph
import mihon.core.concurrency.AppDispatchersHolder
import tachiyomi.data.DatabaseHandler
import tachiyomi.data.MemoColumnAdapter
import tachiyomi.data.chapter.ChapterMapper
import tachiyomi.data.pagebookmark.PageBookmarkMapper
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.manga.interactor.GetCustomMangaInfo
import tachiyomi.domain.manga.interactor.GetFlatMetadataById
import tachiyomi.domain.manga.model.CustomMangaInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager

class MangaBackupCreator(
    private val handler: DatabaseHandler = globalAppGraph.databaseHandler,
    private val getCategories: GetCategories = globalAppGraph.getCategories,
    private val getHistory: GetHistory = globalAppGraph.getHistory,
    // KMK -->
    private val coverCache: CoverCache = globalAppGraph.coverCache,
    // KMK <--
    // SY -->
    private val sourceManager: SourceManager = globalAppGraph.sourceManager,
    private val getCustomMangaInfo: GetCustomMangaInfo = globalAppGraph.getCustomMangaInfo,
    private val getFlatMetadataById: GetFlatMetadataById = globalAppGraph.getFlatMetadataById,
    // SY <--
) {

    suspend operator fun invoke(mangas: List<Manga>, options: BackupOptions): List<BackupManga> {
        val semaphore = Semaphore(4)
        return coroutineScope {
            mangas.map {
                async(AppDispatchersHolder.get().backgroundOps) {
                    semaphore.withPermit {
                        backupManga(it, options)
                    }
                }
            }.awaitAll()
        }
    }

    /**
     * Produces every entry and hands it to [emit] as soon as it is ready, in input order, so the
     * caller can write it to the backup file and release it.
     *
     * [invoke] answers with the whole list because its callers want the entries as a value; a
     * backup file does not. The custom cover rides inside the entry as raw image bytes, so holding
     * every entry holds every cover, and a library with covers then needs a contiguous copy of the
     * whole file on top of that (issue #129). Emitting each entry as it is produced keeps at most
     * [BACKUP_ENTRY_IN_FLIGHT] covers resident at once, whatever the library size.
     *
     * @param emit consumes each entry; it returns before the next entry is produced.
     */
    suspend fun writeEntries(
        mangas: List<Manga>,
        options: BackupOptions,
        emit: suspend (BackupManga) -> Unit,
    ) {
        if (mangas.isEmpty()) return

        val semaphore = Semaphore(4)
        streamInInputOrder(
            items = mangas,
            maxInFlight = BACKUP_ENTRY_IN_FLIGHT,
            workContext = AppDispatchersHolder.get().backgroundOps,
            produce = { manga ->
                semaphore.withPermit {
                    backupManga(manga, options)
                }
            },
            emit = emit,
        )
    }

    private suspend fun backupManga(manga: Manga, options: BackupOptions): BackupManga {
        // Entry for this manga
        val mangaObject = manga.toBackupManga(
            // SY -->
            if (options.customInfo) {
                getCustomMangaInfo.get(manga.id)
            } else {
                null
            },
            // SY <--
        )

        // SY -->
        if (isMergedSourceId(manga.source)) {
            mangaObject.mergedMangaReferences = handler.awaitList {
                mergedQueries.selectByMergeId(manga.id, backupMergedMangaReferenceMapper)
            }
        }

        val source = sourceManager.get(manga.source)?.getMainSource<MetadataSource<*, *>>()
        if (source != null) {
            getFlatMetadataById.await(manga.id)?.let { flatMetadata ->
                mangaObject.flatMetadata = BackupFlatMetadata.copyFrom(flatMetadata)
            }
        }
        // SY <--

        mangaObject.excludedScanlators = handler.awaitList {
            excluded_scanlatorQueries.getExcludedScanlatorsByMangaId(manga.id)
        }

        // KMK -->
        // The custom cover is a file in the cover cache rather than a column, so nothing else in
        // this entry refers to it: without reading it here a restore drops the cover, and the file
        // is keyed by manga id, which a different device assigns differently - the restore re-keys
        // these bytes to the id it gets (see MangaRestorer.restoreCustomCover).
        if (options.customCovers) {
            val coverFile = coverCache.getCustomCoverFile(manga.id)
            readCustomCoverForBackup(coverFile, manga.id)?.let { bytes ->
                mangaObject.customCover = bytes
            }
        }
        // KMK <--

        // KMK --> These toggles live in id-keyed preferences, but a restore assigns new database ids.
        // Carry them with the entry so the restorer can re-key them instead of losing the choice.
        mangaObject.translateEnabled = globalAppGraph.translateMangaStore.isEnabled(manga.id)
        mangaObject.upscaleEnabled = globalAppGraph.upscaleMangaStore.isEnabled(manga.id)
        // KMK <--

        if (options.chapters) {
            // Backup all the chapters
            handler.awaitList {
                chapterQueries.getChaptersByMangaId(
                    mangaId = manga.id,
                    applyScanlatorFilter = 0, // false
                    // KMK -->
                    Manga.CHAPTER_SHOW_NOT_BOOKMARKED,
                    Manga.CHAPTER_SHOW_BOOKMARKED,
                    // KMK <--
                    mapper = backupChapterMapper,
                )
            }
                .takeUnless(List<BackupChapter>::isEmpty)
                ?.let { mangaObject.chapters = it }

            // KMK --> Individual page bookmarks are keyed by chapter URL, not device-local chapter ids.
            val pageBookmarks = handler.awaitList {
                page_bookmarkQueries.getBookmarksByMangaId(manga.id, PageBookmarkMapper::mapPageBookmark)
            }
            if (pageBookmarks.isNotEmpty()) {
                val chapterUrlsById = handler.awaitList {
                    chapterQueries.getChaptersByMangaId(
                        mangaId = manga.id,
                        applyScanlatorFilter = 0,
                        bookmarkUnmask = Manga.CHAPTER_SHOW_NOT_BOOKMARKED,
                        bookmarkMask = Manga.CHAPTER_SHOW_BOOKMARKED,
                        mapper = ChapterMapper::mapChapter,
                    )
                }.associate { it.id to it.url }
                mangaObject.pageBookmarks = PageBookmarkBackupMapping.backup(pageBookmarks, chapterUrlsById)
            }
            // KMK <--
        }

        if (options.categories) {
            // Backup categories for this manga
            val categoriesForManga = getCategories.await(manga.id)
            if (categoriesForManga.isNotEmpty()) {
                // KMK --> `categories` stays the legacy per-parent sort list for old readers;
                // categoryIds is the only lossless link now that subcategories exist.
                mangaObject.categories = categoriesForManga.map { it.order }
                mangaObject.categoryIds = categoriesForManga.map { it.id }
                // KMK <--
            }
        }

        if (options.tracking) {
            val tracks = handler.awaitList { manga_trackQueries.getTracksByMangaId(manga.id, backupTrackMapper) }
            if (tracks.isNotEmpty()) {
                mangaObject.tracking = tracks
            }
        }

        if (options.history) {
            val historyByMangaId = getHistory.await(manga.id)
            if (historyByMangaId.isNotEmpty()) {
                // Two queries for the whole entry rather than one per history row, and a
                // chapter removed since its history was read takes that history with it
                // (mihon#4022) instead of failing the whole backup
                val chapterUrlsById = handler.awaitList {
                    chapterQueries.getChaptersByMangaId(
                        mangaId = manga.id,
                        applyScanlatorFilter = 0,
                        bookmarkUnmask = Manga.CHAPTER_SHOW_NOT_BOOKMARKED,
                        bookmarkMask = Manga.CHAPTER_SHOW_BOOKMARKED,
                        mapper = ChapterMapper::mapChapter,
                    )
                }.associate { it.id to it.url }
                val history = historyByMangaId.mapNotNull { history ->
                    val url = chapterUrlsById[history.chapterId] ?: return@mapNotNull null
                    BackupHistory(url, history.readAt?.time ?: 0L, history.readDuration)
                }
                if (history.isNotEmpty()) {
                    mangaObject.history = history
                }
            }
        }

        return mangaObject
    }
}

private fun Manga.toBackupManga(/* SY --> */customMangaInfo: CustomMangaInfo?/* SY <-- */) =
    BackupManga(
        url = this.url,
        // SY -->
        title = this.ogTitle,
        artist = this.ogArtist,
        author = this.ogAuthor,
        description = this.ogDescription,
        genre = this.ogGenre.orEmpty(),
        status = this.ogStatus.toInt(),
        thumbnailUrl = this.ogThumbnailUrl,
        // SY <--
        favorite = this.favorite,
        source = this.source,
        dateAdded = this.dateAdded,
        viewer = (this.viewerFlags.toInt() and ReadingMode.MASK),
        viewer_flags = this.viewerFlags.toInt(),
        chapterFlags = this.chapterFlags.toInt(),
        updateStrategy = this.updateStrategy,
        lastModifiedAt = this.lastModifiedAt,
        favoriteModifiedAt = this.favoriteModifiedAt,
        lastUpdate = this.lastUpdate,
        nextUpdate = this.nextUpdate,
        fetchInterval = this.fetchInterval,
        version = this.version,
        notes = this.notes,
        initialized = this.initialized,
        memo = MemoColumnAdapter.encode(this.memo),
        // KMK -->
        rereadCount = this.rereadCount,
        // The scanlator controls and chapter blacklist are part of a restored series.
        scanlatorPriority = this.scanlatorPriority,
        blacklistedChapters = this.blacklistedChapters,
        scanlatorRangeRules = this.scanlatorRangeRules,
        isLightNovel = this.isLightNovel,
        rereading = this.rereading,
        rereadStartedAt = this.rereadStartedAt,
        // KMK <--
        // SY -->
    ).also { backupManga ->
        customMangaInfo?.let {
            backupManga.customTitle = it.title
            backupManga.customArtist = it.artist
            backupManga.customAuthor = it.author
            backupManga.customThumbnailUrl = it.thumbnailUrl
            backupManga.customDescription = it.description
            backupManga.customGenre = it.genre
            backupManga.customStatus = it.status?.toInt() ?: 0
        }
    }
// SY <--
