// KMK -->
package eu.kanade.tachiyomi.data.download

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import exh.log.xLogD
import exh.log.xLogE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import mihon.app.di.globalAppGraph
import mihon.core.archive.CbzCrypto
import mihon.core.archive.ZipWriter
import mihon.core.archive.archiveReader
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.ImageUtil
import upscale.UpscaleController
import upscale.core.ReaderKind
import upscale.status.UpscaleStatusHub
import kotlin.coroutines.coroutineContext

/**
 * Upscales a downloaded chapter once the downloader commits it, so later reading is smooth
 * without depending on the reader cache.
 *
 * Runs as WorkManager work rather than inline in the download job: native inference takes
 * minutes on a real chapter and must not stall the per-source download queue (the MTL download
 * hook defers for the same reason). Idempotent by construction - the chapter is rebuilt beside
 * the original and only swapped in at the end, so a cancelled or failed run leaves the download
 * exactly as it was.
 */
class DownloadUpscaleWork(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "download-upscale"
        private const val KEY_MANGA_ID = "mangaId"
        private const val KEY_CHAPTER_ID = "chapterId"
        private const val MAX_ATTEMPTS = 3

        /** Queues the chapter's upscale, keeping one run per chapter. */
        fun enqueue(context: Context, mangaId: Long, chapterId: Long) {
            val request = OneTimeWorkRequestBuilder<DownloadUpscaleWork>()
                .setInputData(workDataOf(KEY_MANGA_ID to mangaId, KEY_CHAPTER_ID to chapterId))
                .addTag(TAG)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(uniqueName(mangaId, chapterId), ExistingWorkPolicy.KEEP, request)
        }

        /** Drops any queued or running upscale for a chapter whose files are being replaced. */
        fun cancel(context: Context, mangaId: Long, chapterId: Long) {
            WorkManager.getInstance(context).cancelUniqueWork(uniqueName(mangaId, chapterId))
        }

        private fun uniqueName(mangaId: Long, chapterId: Long) = "$TAG-$mangaId-$chapterId"
    }

    override suspend fun doWork(): Result {
        val mangaId = inputData.getLong(KEY_MANGA_ID, -1)
        val chapterId = inputData.getLong(KEY_CHAPTER_ID, -1)
        if (mangaId <= 0 || chapterId <= 0) return Result.failure()

        val graph = globalAppGraph
        val preferences = graph.upscalePreferences
        // The toggle is re-read here, not only at enqueue: it may have been turned off since.
        if (!preferences.upscaleDownloads().get()) return Result.success()
        val controller = graph.upscaleController
        val status = controller.status

        try {
            if (preferences.isDownloadUpscaled(chapterId)) return Result.success()
            if (!controller.isEnabledForManga(mangaId)) {
                xLogD("DownloadUpscaleWork: upscaling disabled, manga=$mangaId chapter=$chapterId")
                return Result.success()
            }
            val manga = graph.getManga.await(mangaId) ?: return Result.success()
            val chapter = graph.getChapter.await(chapterId) ?: return Result.success()
            val source = graph.sourceManager.getOrStub(manga.source)
            val chapterDir = graph.downloadProvider.findChapterDir(
                chapter.name,
                chapter.scanlator,
                chapter.url,
                manga.ogTitle.ifBlank { manga.title },
                source,
            ) ?: return Result.success()
            if (!chapterDir.exists()) return Result.success()

            val committed = withIOContext {
                if (chapterDir.isDirectory) {
                    upscaleDirectory(mangaId, chapterId, chapterDir, controller, status)
                } else if (chapterDir.isFile) {
                    upscaleArchive(mangaId, chapterId, chapterDir, controller, status)
                } else {
                    false
                }
            }
            if (committed) {
                preferences.markDownloadUpscaled(chapterId)
                xLogD("DownloadUpscaleWork: done manga=$mangaId chapter=$chapterId")
            }
            return Result.success()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            xLogE("DownloadUpscaleWork failed manga=$mangaId chapter=$chapterId", error)
            return if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
        } finally {
            // Hide the chapter's progress ring if this run published one; the pages stay for
            // the upscale HUD.
            val current = status.chapterStatus(mangaId, chapterId)
            if (current != null && current.totalPages != 0) {
                status.markTotal(mangaId, chapterId, 0)
            }
        }
    }

    /**
     * Upscales a loose-page chapter into a sibling directory and swaps it in when complete.
     * Returns whether it was committed.
     */
    private suspend fun upscaleDirectory(
        mangaId: Long,
        chapterId: Long,
        chapterDir: UniFile,
        controller: UpscaleController,
        status: UpscaleStatusHub,
    ): Boolean {
        val parent = chapterDir.parentFile ?: return false
        val dirName = chapterDir.name.orEmpty()
        if (dirName.isEmpty()) return false
        // A run killed before its finally can leave the scratch directory behind.
        parent.findFile("${dirName}_upscale_tmp")?.delete()
        val tmp = parent.createDirectory("${dirName}_upscale_tmp") ?: return false
        var committed = false
        try {
            val files = chapterDir.listFiles().orEmpty()
                .filter { !it.isDirectory }
                .sortedWith { a, b ->
                    a.name.orEmpty().compareToCaseInsensitiveNaturalOrder(b.name.orEmpty())
                }
            val imageNames = files
                .filter { ImageUtil.isImage(it.name) { it.openInputStream() } }
                .mapNotNull { it.name }
                .toSet()
            status.markTotal(mangaId, chapterId, imageNames.size)

            var pageIndex = 0
            for (file in files) {
                coroutineContext.ensureActive()
                val name = file.name.orEmpty()
                if (name.isEmpty()) continue
                val bytes = file.openInputStream().use { it.readBytes() }
                val output = if (name in imageNames) {
                    controller.upscaleDisplayBytes(
                        mangaId,
                        chapterId,
                        pageIndex++,
                        bytes,
                        ReaderKind.DOWNLOAD,
                    ) ?: bytes
                } else {
                    bytes
                }
                val target = tmp.createFile(name) ?: return false
                target.openOutputStream().use { it.write(output) }
            }
            committed = swapIntoPlace(parent, chapterDir, tmp)
            return committed
        } finally {
            // Never delete after a successful swap: the replacement object may now name the
            // committed chapter.
            if (!committed) tmp.delete()
        }
    }

    /**
     * Upscales every image entry of a CBZ chapter into a sibling archive and swaps it in when
     * complete. Entry names and order are preserved, and the archive keeps the download's
     * encryption setting. Returns whether it was committed.
     */
    private suspend fun upscaleArchive(
        mangaId: Long,
        chapterId: Long,
        chapterDir: UniFile,
        controller: UpscaleController,
        status: UpscaleStatusHub,
    ): Boolean {
        val parent = chapterDir.parentFile ?: return false
        val fileName = chapterDir.name.orEmpty()
        if (fileName.isEmpty()) return false
        // A run killed before its finally can leave the scratch archive behind.
        parent.findFile("${fileName}_upscale_tmp")?.delete()
        val tmp = parent.createFile("${fileName}_upscale_tmp") ?: return false
        var committed = false
        try {
            val archive = chapterDir.archiveReader(applicationContext) ?: return false
            archive.use { reader ->
                val entries = reader.useEntries { list -> list.toList() }
                val imageNames = entries
                    .filter { entry ->
                        entry.isFile &&
                            ImageUtil.isImage(entry.name) { reader.getInputStream(entry.name)!! }
                    }
                    .map { it.name }
                    .toSet()
                status.markTotal(mangaId, chapterId, imageNames.size)

                val encrypt = CbzCrypto.getPasswordProtectDlPref() && CbzCrypto.isPasswordSet()
                ZipWriter(applicationContext, tmp, encrypt).use { writer ->
                    var pageIndex = 0
                    for (entry in entries) {
                        coroutineContext.ensureActive()
                        if (!entry.isFile) continue
                        val bytes = reader.getInputStream(entry.name)?.use { stream ->
                            stream.readBytes()
                        } ?: continue
                        val output = if (entry.name in imageNames) {
                            controller.upscaleDisplayBytes(
                                mangaId,
                                chapterId,
                                pageIndex++,
                                bytes,
                                ReaderKind.DOWNLOAD,
                            ) ?: bytes
                        } else {
                            bytes
                        }
                        writer.write(output, entry.name)
                    }
                }
            }
            committed = swapIntoPlace(parent, chapterDir, tmp)
            return committed
        } finally {
            // Never delete after a successful swap: the replacement object may now name the
            // committed chapter.
            if (!committed) tmp.delete()
        }
    }

    /**
     * Replaces [original] with [replacement] under the original's name. The old files are only
     * removed once the replacement is in place, and restored if the swap fails.
     */
    private fun swapIntoPlace(parent: UniFile, original: UniFile, replacement: UniFile): Boolean {
        val name = original.name.orEmpty()
        if (name.isEmpty()) return false
        val backupName = "${name}_upscale_old"
        // A run killed between the two renames leaves the backup behind. If the chapter is
        // missing, that backup IS the chapter: put it back instead of deleting it.
        val staleBackup = parent.findFile(backupName)
        if (staleBackup != null) {
            if (!original.exists()) {
                staleBackup.renameTo(name)
                return false
            }
            staleBackup.delete()
        }
        if (!original.renameTo(backupName)) return false
        if (!replacement.renameTo(name)) {
            parent.findFile(backupName)?.renameTo(name)
            return false
        }
        parent.findFile(backupName)?.delete()
        return true
    }
}
// KMK <--
