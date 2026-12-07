package eu.kanade.tachiyomi.data.backup.create.creators

import java.io.File
import java.io.IOException

/**
 * Reads a custom cover that is known to be present. A discovered custom cover must not silently
 * disappear from an apparently successful backup: missing-file means no custom cover, but an
 * existing unreadable or empty cover is a backup failure.
 */
fun readCustomCoverForBackup(
    coverFile: File,
    mangaId: Long,
    readBytes: (File) -> ByteArray = { it.readBytes() },
): ByteArray? {
    val coverExists = try {
        coverFile.isFile
    } catch (e: Exception) {
        throw IOException("Failed to inspect custom cover for manga $mangaId", e)
    }
    if (!coverExists) return null

    val bytes = try {
        readBytes(coverFile)
    } catch (e: Exception) {
        throw IOException("Failed to read custom cover for manga $mangaId", e)
    }
    if (bytes.isEmpty()) {
        throw IOException("Custom cover for manga $mangaId is empty; backup was not created")
    }
    return bytes
}
