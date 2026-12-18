package upscale.batch

/**
 * The files a download upscale keeps beside a chapter, and the deletion rule for them.
 *
 * A rewrite is not one file: the scratch chapter (loose pages, also the resume base), the staged
 * CBZ and the backup of the chapter being replaced all live as siblings of the chapter itself.
 * They deliberately outlive a stopped run so it can resume, which means every path that deletes
 * the chapter must delete them too - otherwise a full copy stays on disk, invisible to the app,
 * and the manga directory never empties.
 */
object DownloadScratch {

    /** Scratch chapter: the pages of the run, and what a resume reads. */
    const val TMP_SUFFIX = "_upscale_tmp"

    /** Final CBZ staged before it is swapped over the chapter. */
    const val CBZ_TMP_SUFFIX = "_upscale_cbz_tmp"

    /** The chapter being replaced, kept until the swap is committed. */
    const val BACKUP_SUFFIX = "_upscale_old"

    /** A page still being written; never trusted as complete on resume. */
    const val PART_SUFFIX = ".part"

    /** Bookkeeping inside the scratch chapter: fingerprint and "any page upscaled". */
    const val RESUME_MARKER = ".upscale-resume"

    fun scratchName(chapterDirName: String): String = chapterDirName + TMP_SUFFIX

    fun cbzTmpName(chapterDirName: String): String = chapterDirName + CBZ_TMP_SUFFIX

    fun backupName(chapterDirName: String): String = chapterDirName + BACKUP_SUFFIX

    fun isIncompleteName(name: String): Boolean = name.endsWith(PART_SUFFIX)

    /**
     * Whether [name] is one of the siblings an upscale keeps beside a chapter rather than
     * chapter content itself. The download index must never count one as a downloaded chapter.
     */
    fun isArtifactName(name: String): Boolean =
        name.endsWith(TMP_SUFFIX) || name.endsWith(CBZ_TMP_SUFFIX) || name.endsWith(BACKUP_SUFFIX)

    /**
     * Every artifact that can exist for any spelling of a chapter's directory name
     * (a loose-page folder, a CBZ and the legacy name variants all share one set).
     */
    fun artifactNames(chapterDirNames: Collection<String>): List<String> =
        chapterDirNames
            .filter { it.isNotBlank() }
            .flatMap { listOf(scratchName(it), cbzTmpName(it), backupName(it)) }
            .distinct()

    /**
     * Deletes [node] depth-first.
     *
     * One provider call is not enough for a directory with content: the SAF implementation
     * deletes a single document and refuses a non-empty directory, and that silent failure is
     * what left a full copy of every upscaled chapter behind. Children go first, then the
     * now-empty parent. A node that is already gone simply reports false.
     */
    fun <T> deleteTree(
        node: T,
        children: (T) -> List<T>,
        isDirectory: (T) -> Boolean,
        deleteOne: (T) -> Boolean,
    ): Boolean {
        if (deleteOne(node)) return true
        if (!isDirectory(node)) return false
        children(node).forEach { child -> deleteTree(child, children, isDirectory, deleteOne) }
        return deleteOne(node)
    }
}
