package eu.kanade.tachiyomi.data.download

/**
 * Chapter directories from [selected] that are not also referenced by another manga.
 * [protectedLocations] contains physical locations owned or used by other entries; matching is by
 * location, never by manga title. Order is stable and duplicate locations are returned once.
 */
fun chapterDirsToDelete(selected: List<String>, protectedLocations: Set<String>): List<String> =
    selected.filterNot { it in protectedLocations }.distinct()
