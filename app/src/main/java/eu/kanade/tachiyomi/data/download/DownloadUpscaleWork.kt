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
import upscale.batch.DownloadScratch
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

        /**
         * Removes the scratch chapter, the staged archive and the backup a cancelled or
         * interrupted upscale leaves beside the chapter. Called wherever the chapter's download
         * is deleted or replaced: those siblings are invisible to the rest of the app, so
         * nothing else would ever remove them.
         */
        fun discardArtifacts(mangaDir: UniFile, chapterDirNames: Collection<String>) {
            DownloadScratch.artifactNames(chapterDirNames).forEach { name ->
                mangaDir.findFile(name)?.let { artifact ->
                    if (!artifact.deleteTree()) {
                        xLogE("DownloadUpscaleWork: failed to delete $name")
                    }
                }
            }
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
            val chapterNames = graph.downloadProvider.getValidChapterDirNames(
                chapter.name,
                chapter.scanlator,
                chapter.url,
            )
            val mangaDir = graph.downloadProvider.findMangaDir(manga.ogTitle.ifBlank { manga.title }, source)
            // A swap the OS killed between its two renames leaves the chapter under the backup
            // name. Put it back first: otherwise the chapter reads as missing, the app can never
            // delete its files, and the upscale below would discard the only copy.
            val backupUnrestored = mangaDir?.let { restoreInterruptedSwap(it, chapterNames) } == true

            val chapterDir = graph.downloadProvider.findChapterDir(
                chapter.name,
                chapter.scanlator,
                chapter.url,
                manga.ogTitle.ifBlank { manga.title },
                source,
            )
            if (chapterDir == null || !chapterDir.exists()) {
                // The download is gone, so its upscale is too: clean the scratch and backup a
                // stopped run left behind instead of returning silently. A backup that could not
                // be put back is the only copy left - keep it.
                if (!backupUnrestored) mangaDir?.let { discardArtifacts(it, chapterNames) }
                return Result.success()
            }

            val result = withIOContext {
                // Reading outranks this rewrite: it shares the same inference budget and this
                // work replaces the chapter's files. Waits here for the first page, and again
                // between pages and before the swap.
                ReaderUpscaleGate.awaitNoReaders()
                when {
                    chapterDir.isDirectory -> upscaleDirectory(mangaId, chapterId, chapterDir, controller, status)
                    chapterDir.isFile -> upscaleArchive(mangaId, chapterId, chapterDir, controller, status)
                    else -> UpscaleResult.Skipped
                }
            }
            return when (result) {
                is UpscaleResult.Committed -> {
                    preferences.markDownloadUpscaled(chapterId)
                    xLogD("DownloadUpscaleWork: done manga=$mangaId chapter=$chapterId pages=${result.pages}")
                    Result.success()
                }
                UpscaleResult.Retry -> {
                    // The scratch chapter is complete but the swap did not happen (a leftover
                    // backup, a busy provider). Returning success here is what stopped the
                    // upscale for good; retrying keeps the scratch and finishes the swap.
                    xLogD("DownloadUpscaleWork: swap did not complete, retrying manga=$mangaId chapter=$chapterId")
                    if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
                }
                UpscaleResult.Skipped -> {
                    // Nothing was actually upscaled (every page fell back), so the chapter must
                    // not be marked: the marker is what stops the reader from upscaling it at
                    // display time, and it would otherwise stay un-upscaled forever.
                    xLogD("DownloadUpscaleWork: nothing upscaled manga=$mangaId chapter=$chapterId")
                    Result.success()
                }
            }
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
     */
    private suspend fun upscaleDirectory(
        mangaId: Long,
        chapterId: Long,
        chapterDir: UniFile,
        controller: UpscaleController,
        status: UpscaleStatusHub,
    ): UpscaleResult {
        val parent = chapterDir.parentFile ?: return UpscaleResult.Skipped
        val dirName = chapterDir.name.orEmpty()
        if (dirName.isEmpty()) return UpscaleResult.Skipped
        val entries = chapterDir.listFiles().orEmpty()
            .filter { !it.isDirectory }
            .sortedWith { a, b ->
                a.name.orEmpty().compareToCaseInsensitiveNaturalOrder(b.name.orEmpty())
            }
            .mapNotNull { file ->
                val name = file.name?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                ChapterEntry(name, file.length()) { file.openInputStream() }
            }
        val tmp = scratchDirectory(parent, DownloadScratch.scratchName(dirName)) ?: return UpscaleResult.Skipped
        val pass = upscaleEntries(mangaId, chapterId, controller, status, chapterDir, tmp, entries) { name, bytes ->
            writeEntry(tmp, name, bytes)
        }
        if (pass == null || !pass.anythingUpscaled) {
            // Nothing in the scratch chapter was upscaled: it would never be swapped in.
            if (pass != null) tmp.deleteTree()
            return UpscaleResult.Skipped
        }
        ReaderUpscaleGate.awaitNoReaders()
        // The chapter can be deleted while this run is in the background; swapping afterwards
        // would put it back over the deletion.
        coroutineContext.ensureActive()
        if (!chapterDir.exists()) {
            tmp.deleteTree()
            return UpscaleResult.Skipped
        }
        if (!swapIntoPlace(parent, chapterDir, tmp)) {
            // The marker stays in the scratch, so the retry resumes instead of redoing pages.
            return UpscaleResult.Retry
        }
        // The marker is bookkeeping, not chapter content; after the swap the scratch IS the
        // chapter, so remove it there.
        parent.findFile(dirName)?.findFile(DownloadScratch.RESUME_MARKER)?.delete()
        return UpscaleResult.Committed(pass.upscaledPages.coerceAtLeast(1))
    }

    /**
     * Upscales every image entry of a CBZ chapter into a sibling scratch directory, then writes
     * the final archive from it and swaps it in. Entry names and order are preserved, and the
     * archive keeps the download's encryption setting.
     */
    private suspend fun upscaleArchive(
        mangaId: Long,
        chapterId: Long,
        chapterDir: UniFile,
        controller: UpscaleController,
        status: UpscaleStatusHub,
    ): UpscaleResult {
        val parent = chapterDir.parentFile ?: return UpscaleResult.Skipped
        val fileName = chapterDir.name.orEmpty()
        if (fileName.isEmpty()) return UpscaleResult.Skipped
        val tmp = scratchDirectory(parent, DownloadScratch.scratchName(fileName)) ?: return UpscaleResult.Skipped
        val archive = chapterDir.archiveReader(applicationContext) ?: return UpscaleResult.Skipped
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
            val pass = upscaleEntries(mangaId, chapterId, controller, status, chapterDir, tmp, entries) { name, bytes ->
                writeEntry(tmp, name, bytes)
            }
            if (pass == null || !pass.anythingUpscaled) {
                if (pass != null) tmp.deleteTree()
                return UpscaleResult.Skipped
            }

            // The scratch chapter is plain loose pages, so the encrypted CBZ is written once,
            // at the end, in the original entry order.
            val cbzName = DownloadScratch.cbzTmpName(fileName)
            parent.findFile(cbzName)?.deleteTree()
            val cbz = parent.createFile(cbzName) ?: return UpscaleResult.Skipped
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
                coroutineContext.ensureActive()
                if (!chapterDir.exists()) {
                    tmp.deleteTree()
                    return UpscaleResult.Skipped
                }
                committed = swapIntoPlace(parent, chapterDir, cbz)
                return if (committed) {
                    UpscaleResult.Committed(pass.upscaledPages.coerceAtLeast(1))
                } else {
                    UpscaleResult.Retry
                }
            } finally {
                if (committed) tmp.deleteTree() else cbz.delete()
            }
        }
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

    /** What one chapter rewrite produced. */
    private sealed interface UpscaleResult {
        /** The rewritten chapter replaced the original; [pages] exist upscaled. */
        data class Committed(val pages: Int) : UpscaleResult

        /** Nothing was upscaled, and no scratch is left. */
        data object Skipped : UpscaleResult

        /** The scratch chapter is complete but the swap did not happen: keep it and retry. */
        data object Retry : UpscaleResult
    }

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
        // A page is written under a .part name and renamed only when complete, so a run the OS
        // killed mid-write leaves a partial file that must be discarded, never resumed.
        val existing = tmp.listFiles().orEmpty().toList()
        existing.filter { DownloadScratch.isIncompleteName(it.name.orEmpty()) }.forEach { it.delete() }
        val written = DownloadResume.completedNames(existing.mapNotNull { it.name })
        val resume = DownloadResume.decide(resumeMarker(tmp), fingerprint, written)
        if (resume.wipe) {
            tmp.listFiles()?.forEach { it.delete() }
            writeResumeMarker(tmp, DownloadResume.marker(fingerprint, anythingUpscaled = false))
        }
        var anythingUpscaled = resume.anythingUpscaled
        val resumed = entries.map { it.name }.filterTo(mutableSetOf()) { it in resume.resumed }
        // Whole-chapter ring: a resumed run continues from the pages an earlier one wrote
        // instead of restarting the count it shows.
        val resumedImageCount = imageEntries.count { it.name in resumed }
        status.markTotal(mangaId, chapterId, imageEntries.size)
        status.markProgress(mangaId, chapterId, resumedImageCount)
        var processedThisRun = 0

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
            // Reported by the producer, so the ring keeps moving past the HUD's page cap.
            status.markProgress(mangaId, chapterId, resumedImageCount + ++processedThisRun)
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
        tmp.findFile(DownloadScratch.RESUME_MARKER)?.openInputStream()?.use { it.readBytes().decodeToString() }
    }.getOrNull()

    private fun writeResumeMarker(tmp: UniFile, content: String) {
        runCatching {
            val file = tmp.findFile(DownloadScratch.RESUME_MARKER)
                ?: tmp.createFile(DownloadScratch.RESUME_MARKER) ?: return
            file.openOutputStream().use { it.write(content.toByteArray()) }
        }
    }

    /**
     * Writes one chapter entry into the scratch chapter atomically: the bytes go to a `.part`
     * name that is renamed only once complete. A run killed mid-write then leaves a file the
     * resume pass discards instead of trusting a half-written page.
     */
    private fun writeEntry(destination: UniFile, name: String, bytes: ByteArray): Boolean {
        val partName = name + DownloadScratch.PART_SUFFIX
        destination.findFile(partName)?.delete()
        val part = destination.createFile(partName) ?: return false
        try {
            part.openOutputStream().use { it.write(bytes) }
        } catch (error: Exception) {
            part.delete()
            throw error
        }
        if (part.renameTo(name)) return true
        part.delete()
        return false
    }

    /**
     * Puts back a chapter an interrupted swap left under its backup name.
     *
     * [swapIntoPlace] renames the chapter away before the replacement is renamed in, so a run
     * killed between the two leaves the only copy under `_upscale_old`. Without this the chapter
     * reads as missing and nothing in the app can reach its files again.
     */
    private fun restoreInterruptedSwap(mangaDir: UniFile, chapterNames: List<String>): Boolean {
        for (name in chapterNames) {
            val backup = mangaDir.findFile(DownloadScratch.backupName(name)) ?: continue
            if (mangaDir.findFile(name) != null) continue
            if (backup.renameTo(name)) {
                xLogD("DownloadUpscaleWork: restored interrupted swap $name")
            } else {
                xLogE("DownloadUpscaleWork: could not restore interrupted swap $name")
                return true
            }
        }
        return false
    }

    /**
     * Replaces [original] with [replacement] under the original's name. The old files are only
     * removed once the replacement is in place, and restored if the swap fails.
     */
    private fun swapIntoPlace(parent: UniFile, original: UniFile, replacement: UniFile): Boolean {
        val name = original.name.orEmpty()
        if (name.isEmpty()) return false
        val backupName = DownloadScratch.backupName(name)
        // A run killed between the two renames leaves the backup behind. If the chapter is
        // missing, that backup IS the chapter: put it back instead of deleting it.
        val staleBackup = parent.findFile(backupName)
        if (staleBackup != null) {
            if (!original.exists()) {
                staleBackup.renameTo(name)
                return false
            }
            // One provider call cannot delete a directory with content, and leaving the backup
            // makes the rename below fail forever - the upscale would never commit again.
            if (!staleBackup.deleteTree()) {
                xLogE("DownloadUpscaleWork: could not remove stale backup $backupName")
                return false
            }
        }
        if (!original.renameTo(backupName)) return false
        if (!replacement.renameTo(name)) {
            parent.findFile(backupName)?.renameTo(name)
            return false
        }
        parent.findFile(backupName)?.let { backup ->
            if (!backup.deleteTree()) {
                // The upscale is committed; only the old copy is left. It is removed by the next
                // run or chapter delete, so the chapter itself must not be failed for it.
                xLogE("DownloadUpscaleWork: could not remove backup $backupName after swap")
            }
        }
        return true
    }
}
// KMK <--
