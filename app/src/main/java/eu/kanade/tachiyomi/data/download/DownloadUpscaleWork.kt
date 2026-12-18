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
import upscale.app.ReaderUpscaleGate
import upscale.batch.DownloadResume
import upscale.batch.PageBatch
import upscale.batch.PageGeometry
import upscale.batch.UpscalePage
import upscale.core.ReaderKind
import upscale.native.PageBitmap
import upscale.status.UpscaleStatusHub
import java.io.InputStream
import kotlin.coroutines.coroutineContext

/**
 * Upscales a downloaded chapter once the downloader commits it, so later reading is smooth
 * without depending on the reader cache.
 *
 * Runs as WorkManager work rather than inline in the download job: native inference takes
 * minutes on a real chapter and must not stall the per-source download queue (the MTL download
 * hook defers for the same reason). Idempotent and resumable by construction - the chapter is
 * rebuilt beside the original in a scratch directory and only swapped in at the end, and a run
 * the OS stops (WorkManager jobs have an execution ceiling) resumes from the pages already in
 * that scratch directory instead of starting over.
 *
 * Consecutive short same-width pages go through one stitched inference instead of one per page;
 * entry names and order are preserved and each page is written back on its own. See
 * upscale/AGENTS.md.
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

        /** Scratch-chapter bookkeeping: the chapter fingerprint and "any page upscaled". */
        private const val RESUME_MARKER = ".upscale-resume"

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

        /** Drops every queued or running download upscale, for when the feature is turned off. */
        fun cancelAll(context: Context) {
            WorkManager.getInstance(context).cancelAllWorkByTag(TAG)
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

            val upscaledPages = withIOContext {
                // Reading outranks this rewrite: it shares the same inference budget and this
                // work replaces the chapter's files. Waits here for the first page, and again
                // between pages and before the swap.
                ReaderUpscaleGate.awaitNoReaders()
                if (chapterDir.isDirectory) {
                    upscaleDirectory(mangaId, chapterId, chapterDir, controller, status)
                } else if (chapterDir.isFile) {
                    upscaleArchive(mangaId, chapterId, chapterDir, controller, status)
                } else {
                    -1
                }
            }
            if (upscaledPages > 0) {
                preferences.markDownloadUpscaled(chapterId)
                xLogD("DownloadUpscaleWork: done manga=$mangaId chapter=$chapterId pages=$upscaledPages")
            } else {
                // Nothing was actually upscaled (every page fell back or the swap did not
                // happen), so the chapter must not be marked: the marker is what stops the
                // reader from upscaling it at display time, and it would otherwise stay
                // un-upscaled forever.
                xLogD("DownloadUpscaleWork: nothing upscaled manga=$mangaId chapter=$chapterId")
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
     * Returns the number of upscaled pages when committed, -1 otherwise.
     */
    private suspend fun upscaleDirectory(
        mangaId: Long,
        chapterId: Long,
        chapterDir: UniFile,
        controller: UpscaleController,
        status: UpscaleStatusHub,
    ): Int {
        val parent = chapterDir.parentFile ?: return -1
        val dirName = chapterDir.name.orEmpty()
        if (dirName.isEmpty()) return -1
        val entries = chapterDir.listFiles().orEmpty()
            .filter { !it.isDirectory }
            .sortedWith { a, b ->
                a.name.orEmpty().compareToCaseInsensitiveNaturalOrder(b.name.orEmpty())
            }
            .mapNotNull { file ->
                val name = file.name?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                ChapterEntry(name, file.length()) { file.openInputStream() }
            }
        val tmp = scratchDirectory(parent, "${dirName}_upscale_tmp") ?: return -1
        val pass = upscaleEntries(mangaId, chapterId, controller, status, chapterDir, tmp, entries) { name, bytes ->
            val target = tmp.createFile(name) ?: return@upscaleEntries false
            target.openOutputStream().use { it.write(bytes) }
            true
        }
        if (pass == null || !pass.anythingUpscaled) {
            // Nothing in the scratch chapter was upscaled: it would never be swapped in.
            if (pass != null) tmp.delete()
            return -1
        }
        // The marker is bookkeeping, not chapter content.
        tmp.findFile(RESUME_MARKER)?.delete()
        ReaderUpscaleGate.awaitNoReaders()
        val committed = swapIntoPlace(parent, chapterDir, tmp)
        return if (committed) pass.upscaledPages.coerceAtLeast(1) else -1
    }

    /**
     * Upscales every image entry of a CBZ chapter into a sibling scratch directory, then writes
     * the final archive from it and swaps it in. Entry names and order are preserved, and the
     * archive keeps the download's encryption setting. Returns the number of upscaled pages when
     * committed, -1 otherwise.
     */
    private suspend fun upscaleArchive(
        mangaId: Long,
        chapterId: Long,
        chapterDir: UniFile,
        controller: UpscaleController,
        status: UpscaleStatusHub,
    ): Int {
        val parent = chapterDir.parentFile ?: return -1
        val fileName = chapterDir.name.orEmpty()
        if (fileName.isEmpty()) return -1
        val tmp = scratchDirectory(parent, "${fileName}_upscale_tmp") ?: return -1
        val archive = chapterDir.archiveReader(applicationContext) ?: return -1
        var pass: UpscalePass? = null
        archive.use { reader ->
            val entries = reader.useEntries { list -> list.toList() }
                .filter { it.isFile }
                .map { entry ->
                    // The archive cannot report an entry's size cheaply, so the byte cap sees 0
                    // here; the pixel caps are the real memory bound.
                    ChapterEntry(entry.name, byteCount = 0L) {
                        reader.getInputStream(entry.name)
                            ?: error("archive entry vanished: ${entry.name}")
                    }
                }
            pass = upscaleEntries(mangaId, chapterId, controller, status, chapterDir, tmp, entries) { name, bytes ->
                val target = tmp.createFile(name) ?: return@upscaleEntries false
                target.openOutputStream().use { it.write(bytes) }
                true
            }
            val finished = pass
            if (finished == null || !finished.anythingUpscaled) {
                if (finished != null) tmp.delete()
                return -1
            }

            // The scratch chapter is plain loose pages, so the encrypted CBZ is written once,
            // at the end, in the original entry order.
            val cbzName = "${fileName}_upscale_cbz_tmp"
            parent.findFile(cbzName)?.delete()
            val cbz = parent.createFile(cbzName) ?: return -1
            var committed = false
            try {
                val encrypt = CbzCrypto.getPasswordProtectDlPref() && CbzCrypto.isPasswordSet()
                ZipWriter(applicationContext, cbz, encrypt).use { writer ->
                    for (entry in entries) {
                        val page = tmp.findFile(entry.name) ?: error("scratch page missing: ${entry.name}")
                        writer.write(page.openInputStream().use { it.readBytes() }, entry.name)
                    }
                }
                ReaderUpscaleGate.awaitNoReaders()
                committed = swapIntoPlace(parent, chapterDir, cbz)
                return if (committed) finished.upscaledPages.coerceAtLeast(1) else -1
            } finally {
                if (committed) tmp.delete() else cbz.delete()
            }
        }
        return -1
    }

    /**
     * One chapter entry: a directory file or an archive member. [byteCount] is 0 when the
     * container cannot report it cheaply; [open] yields a fresh stream each call.
     */
    private class ChapterEntry(
        val name: String,
        val byteCount: Long,
        val open: () -> InputStream,
    ) {
        fun read(): ByteArray = open().use { it.readBytes() }
    }

    /** What one pass over a chapter produced. */
    private class UpscalePass(
        /** Pages upscaled by this run. */
        val upscaledPages: Int,
        /** Whether the scratch chapter holds any upscaled page, this run or an earlier one. */
        val anythingUpscaled: Boolean,
    )

    /**
     * The chapter's scratch directory, resumed when present.
     *
     * A previous run may have been stopped by the OS or killed, so the scratch chapter is only
     * discarded when [upscaleEntries] finds it belongs to different chapter content.
     */
    private fun scratchDirectory(parent: UniFile, name: String): UniFile? {
        parent.findFile(name)?.let { existing ->
            if (existing.isDirectory) return existing
            // A stale scratch archive from the old one-file scheme cannot be resumed.
            existing.delete()
        }
        return parent.createDirectory(name)
    }

    /**
     * Upscales one chapter's entries in order into [tmp], batching consecutive image entries
     * and resuming pages an earlier run already wrote.
     *
     * The scratch chapter is fingerprinted against the source container, the entry list and the
     * resolved upscale identity; a mismatch wipes it so pages from a different chapter or a
     * different model can never be mixed. Returns null when a write failed.
     */
    private suspend fun upscaleEntries(
        mangaId: Long,
        chapterId: Long,
        controller: UpscaleController,
        status: UpscaleStatusHub,
        container: UniFile,
        tmp: UniFile,
        entries: List<ChapterEntry>,
        write: (name: String, bytes: ByteArray) -> Boolean,
    ): UpscalePass? {
        val imageEntries = entries.filter { entry ->
            runCatching { ImageUtil.isImage(entry.name) { entry.open() } }.getOrDefault(false)
        }

        // One page's bytes resolve the identity the scratch chapter is keyed on.
        val probeBytes = imageEntries.firstOrNull()?.let { runCatching { it.read() }.getOrNull() }
        val identity = probeBytes?.let { controller.downloadBatchIdentity(it) } ?: "none"
        val fingerprint = DownloadResume.fingerprint(
            containerLength = container.length(),
            containerLastModified = container.lastModified(),
            entries = entries.map { it.name to it.byteCount },
            identity = identity,
        )
        val written = tmp.listFiles().orEmpty().mapNotNull { it.name }.toSet()
        val resume = DownloadResume.decide(resumeMarker(tmp), fingerprint, written)
        if (resume.wipe) {
            tmp.listFiles()?.forEach { it.delete() }
            writeResumeMarker(tmp, DownloadResume.marker(fingerprint, anythingUpscaled = false))
        }
        var anythingUpscaled = resume.anythingUpscaled
        val resumed = entries.map { it.name }.filterTo(mutableSetOf()) { it in resume.resumed }
        status.markTotal(mangaId, chapterId, imageEntries.count { it.name !in resumed })

        // Measurement pass: header-only bounds and byte count per image, plus one page's bytes
        // so the controller can resolve the native scale the batch caps derive from.
        val geometries = mutableListOf<PageGeometry>()
        val pageIndexByName = mutableMapOf<String, Int>()
        val entryByPage = mutableMapOf<Int, ChapterEntry>()
        var sampleBytes: ByteArray? = probeBytes
        var pageIndex = 0
        for (entry in imageEntries) {
            val index = pageIndex++
            pageIndexByName[entry.name] = index
            entryByPage[index] = entry
            if (entry.name in resumed) continue
            val bounds = runCatching { entry.open().use { PageBitmap.decodeBounds(it) } }.getOrNull() ?: continue
            geometries += PageGeometry(index, bounds.first, bounds.second, entry.byteCount)
            if (sampleBytes == null) sampleBytes = runCatching { entry.read() }.getOrNull()
        }
        val batchedPages = mutableMapOf<Int, PageBatch>()
        controller.planDownloadBatches(geometries, sampleBytes).forEach { batch ->
            batch.pages.forEach { batchedPages[it.index] = batch }
        }

        // Original bytes and batch outputs are held only until their entry is written.
        val bytesByPage = mutableMapOf<Int, ByteArray>()
        val outputsByPage = mutableMapOf<Int, ByteArray?>()
        var upscaledPages = 0

        for (entry in entries) {
            coroutineContext.ensureActive()
            ReaderUpscaleGate.awaitNoReaders()
            if (entry.name in resumed) continue
            val page = pageIndexByName[entry.name]
            if (page == null) {
                if (!write(entry.name, entry.read())) return null
                continue
            }
            val bytes = bytesByPage[page] ?: entry.read()
            if (!outputsByPage.containsKey(page)) {
                // Runs at the batch's first entry, in page order, so every member is still ahead.
                val members = batchedPages[page]?.pages ?: listOf(PageGeometry(page, 0, 0))
                val batchPages = members.map { member ->
                    val memberBytes = if (member.index == page) {
                        bytes
                    } else {
                        // Every member is an image entry measured in the first pass; a missing
                        // one is a broken chapter, not a page to replace with empty bytes.
                        entryByPage.getValue(member.index).read()
                    }
                    bytesByPage[member.index] = memberBytes
                    UpscalePage(member.index, memberBytes)
                }
                val outputs = controller.upscaleDownloadBatch(mangaId, chapterId, batchPages)
                batchPages.forEachIndexed { i, batched -> outputsByPage[batched.pageIndex] = outputs[i] }
            }
            val original = bytesByPage.remove(page) ?: bytes
            val output = outputsByPage.remove(page)
            if (!write(entry.name, output ?: original)) return null
            if (output != null) {
                upscaledPages++
                if (!anythingUpscaled) {
                    // Written after the page, so the marker never claims a page that is not there.
                    anythingUpscaled = true
                    writeResumeMarker(tmp, DownloadResume.marker(fingerprint, anythingUpscaled = true))
                }
            }
        }
        return UpscalePass(upscaledPages, anythingUpscaled)
    }

    private fun resumeMarker(tmp: UniFile): String? = runCatching {
        tmp.findFile(RESUME_MARKER)?.openInputStream()?.use { it.readBytes().decodeToString() }
    }.getOrNull()

    private fun writeResumeMarker(tmp: UniFile, content: String) {
        runCatching {
            val file = tmp.findFile(RESUME_MARKER) ?: tmp.createFile(RESUME_MARKER) ?: return
            file.openOutputStream().use { it.write(content.toByteArray()) }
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
