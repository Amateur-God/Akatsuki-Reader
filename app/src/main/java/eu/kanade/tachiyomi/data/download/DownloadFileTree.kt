package eu.kanade.tachiyomi.data.download

import com.hippo.unifile.UniFile
import upscale.batch.DownloadScratch

/**
 * Deletes this file or directory tree.
 *
 * A single [UniFile.delete] is not enough for a directory with content: the SAF implementation
 * deletes one document at a time and refuses a non-empty directory, which is why a chapter
 * folder of images had to be emptied before it could be removed. The walk itself is
 * [DownloadScratch.deleteTree] (pure and harnessed); this adapter only supplies UniFile.
 */
internal fun UniFile.deleteTree(): Boolean = DownloadScratch.deleteTree(
    node = this,
    children = { it.listFiles().orEmpty().toList() },
    isDirectory = { it.isDirectory },
    deleteOne = { it.delete() },
)
