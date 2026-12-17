package eu.kanade.tachiyomi.data.cache

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Stores custom gallery cover files for custom series folders under `series_covers/`.
 * One deterministic file per series id (`series_<id>`) avoids accumulating orphan files; Coil
 * cache invalidation uses `coverUpdatedAt` in the database as part of the memory cache key.
 */
@Inject
@SingleIn(AppScope::class)
class SeriesCoverCache(
    private val context: Context,
) {
    private val coverDir: File
        get() = context.getExternalFilesDir(SERIES_COVERS_DIR)
            ?: File(context.filesDir, SERIES_COVERS_DIR).also { it.mkdirs() }

    /** Returns the custom cover file for [seriesId], or null when none exists on disk. */
    fun getCoverFile(seriesId: Long): File? {
        return fileFor(seriesId).takeIf { it.isFile && it.length() > 0L }
    }

    /** Writes [inputStream] atomically as the custom cover for [seriesId]. */
    @Throws(IOException::class)
    fun setCover(seriesId: Long, inputStream: InputStream) {
        val dir = coverDir.apply { mkdirs() }
        val target = File(dir, fileName(seriesId))
        val temp = File(dir, "${fileName(seriesId)}.tmp")
        try {
            temp.outputStream().use { out ->
                val copied = inputStream.copyTo(out)
                if (copied <= 0L) {
                    throw IOException("Series cover stream for series $seriesId was empty")
                }
            }
            if (target.exists() && !target.delete()) {
                throw IOException("Failed to replace existing series cover for series $seriesId")
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
            }
        } finally {
            if (temp.exists()) {
                temp.delete()
            }
        }
    }

    /** Removes the custom cover file for [seriesId], returning true if deleted. */
    fun deleteCover(seriesId: Long): Boolean {
        val file = fileFor(seriesId)
        return !file.exists() || file.delete()
    }

    /** Deletes custom cover files for all [seriesIds]. */
    fun deleteCovers(seriesIds: Iterable<Long>) {
        seriesIds.forEach { deleteCover(it) }
    }

    private fun fileFor(seriesId: Long): File = File(coverDir, fileName(seriesId))

    private fun fileName(seriesId: Long): String = "series_$seriesId"

    companion object {
        private const val SERIES_COVERS_DIR = "series_covers"
    }
}
