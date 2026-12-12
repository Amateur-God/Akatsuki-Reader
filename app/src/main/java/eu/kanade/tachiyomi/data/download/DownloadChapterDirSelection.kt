package eu.kanade.tachiyomi.data.download

/**
 * Chapter directories from [selected] that are not also referenced by another manga.
 * [protectedLocations] contains physical locations owned or used by other entries; matching is by
 * location, never by manga title. Order is stable and duplicate locations are returned once.
 */
fun chapterDirsToDelete(selected: List<String>, protectedLocations: Set<String>): List<String> =
    selected.filterNot { it in protectedLocations }.distinct()

/**
 * Cache names to forget after [deletedDirNames] were removed from disk.
 *
 * A chapter can be cached under several spellings - [validNamesByChapter] is each chapter's
 * full set from `DownloadProvider.getValidChapterDirNames`, and a CBZ is cached as the bare
 * name while the file on disk is `name.cbz`. Removing only the on-disk name left the chapter
 * reading as downloaded forever. A directory no chapter claims (legacy layout) is removed by
 * its exact name. Order is stable and duplicates are returned once.
 */
fun chapterCacheNamesToForget(
    deletedDirNames: List<String>,
    validNamesByChapter: List<List<String>>,
): List<String> {
    val toRemove = LinkedHashSet<String>()
    deletedDirNames.forEach { name ->
        if (name.isEmpty()) return@forEach
        val chapterNames = validNamesByChapter.firstOrNull { name in it }
        if (chapterNames != null) {
            toRemove += chapterNames
        } else {
            toRemove += name
        }
    }
    return toRemove.toList()
}
