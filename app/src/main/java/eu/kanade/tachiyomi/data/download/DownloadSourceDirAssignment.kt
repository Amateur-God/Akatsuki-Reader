package eu.kanade.tachiyomi.data.download

/**
 * The pure half of [DownloadCache]'s rescan: which source ids own which on-disk directory.
 *
 * No Android imports on purpose — the policy that decides whether a downloaded chapter still
 * counts as downloaded after a restart is asserted off-device (see
 * `app/src/test/.../DownloadSourceDirAssignmentTest.kt`).
 */
internal object DownloadSourceDirAssignment {

    /**
     * Builds the lookup a rescan needs: a source's directory name (lower-cased) to **every**
     * source id that produces it.
     *
     * Two registered sources can share a directory name: the built-in Komga and a Komga
     * extension served through it (the "delegated sources" substitution in
     * `AndroidSourceManager.delegateToBuiltInKomga`) both stringify to `Komga (ALL)` while
     * keeping their own ids, so both write into the same on-disk directory. A single-valued
     * map (`associate { name to id }`) silently keeps only the last of the colliding ids, and
     * after a restart every chapter of the dropped id reports not-downloaded although its
     * files are still in the download folder (issue #126). The in-session path never sees
     * this because `DownloadCache.addChapter` keys the cache by the manga's id directly.
     */
    fun sourceIdsByDirName(sources: List<Pair<String, Long>>): Map<String, List<Long>> =
        sources.groupBy({ it.first.lowercase() }, { it.second })

    /**
     * Assigns each on-disk source directory to **every** source id whose directory name maps
     * to it — the post-restart reconstruction of `DownloadCache`'s source-dir map. Returns
     * `(sourceId, dirName)` pairs, one per owning id; a directory no known source claims is
     * left unassigned.
     */
    fun assignDiskDirs(
        diskDirNames: List<String>,
        sourceIdsByDirName: Map<String, List<Long>>,
    ): List<Pair<Long, String>> =
        diskDirNames
            .filter { it.isNotBlank() }
            .flatMap { dirName ->
                sourceIdsByDirName[dirName.lowercase()].orEmpty().map { sourceId -> sourceId to dirName }
            }

    /**
     * A chapter directory as a physical location, independent of which source ids can read it.
     * [sourceRoot] identifies the source directory; [mangaName] and [chapterName] identify the
     * directory beneath it. Several source ids sharing one source directory contribute one row.
     */
    data class ChapterLocation(
        val sourceRoot: String,
        val mangaName: String,
        val chapterName: String,
    )

    /** Number of distinct chapter directories, not number of source-id views onto them. */
    fun totalChapterCount(locations: List<ChapterLocation>): Int = locations.distinct().size
}
