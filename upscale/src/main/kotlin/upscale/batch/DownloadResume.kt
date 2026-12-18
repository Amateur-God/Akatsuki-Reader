package upscale.batch

/** What a scratch chapter's marker says about the run that wrote it. */
data class ResumeState(
    /** The scratch chapter belongs to different content or settings and must be wiped. */
    val wipe: Boolean,
    /** Any page upscaled, this run or an earlier one. */
    val anythingUpscaled: Boolean,
    /** Entry names already written and safe to skip. */
    val resumed: Set<String>,
)

/**
 * Decides whether a stopped download upscale can continue from its scratch chapter.
 *
 * WorkManager jobs are stopped by the OS after an execution ceiling, so a chapter that takes
 * longer than one window is normal. The scratch chapter is only reused when its marker matches
 * the current chapter content and upscale identity; otherwise pages upscaled from another
 * chapter or another model would be mixed into this one.
 *
 * Pure so the state machine can be asserted off-device; the worker owns the file I/O.
 */
object DownloadResume {

    fun decide(storedMarker: String?, fingerprint: String, writtenNames: Set<String>): ResumeState {
        val lines = storedMarker?.lineSequence()?.toList().orEmpty()
        if (lines.firstOrNull() != fingerprint) {
            return ResumeState(wipe = true, anythingUpscaled = false, resumed = emptySet())
        }
        return ResumeState(
            wipe = false,
            anythingUpscaled = lines.elementAtOrNull(1)?.trim() == "1",
            resumed = writtenNames,
        )
    }

    /**
     * Identifies the chapter content and the upscale settings a scratch chapter belongs to.
     * [entries] is each entry's name and known byte count (0 when unknown).
     */
    fun fingerprint(
        containerLength: Long,
        containerLastModified: Long,
        entries: List<Pair<String, Long>>,
        identity: String,
    ): String {
        val names = entries.joinToString("\u0000") { it.first }
        val bytes = entries.sumOf { it.second }
        return "$containerLength:$containerLastModified:${entries.size}:$bytes:${names.hashCode()}:$identity"
    }

    /** The marker's on-disk form: fingerprint, then whether anything was upscaled. */
    fun marker(fingerprint: String, anythingUpscaled: Boolean): String =
        "$fingerprint\n${if (anythingUpscaled) 1 else 0}\n"

    /**
     * The scratch names a resume may trust: everything except a page a stopped run left
     * half-written (`.part`). Those are discarded and rewritten, never resumed.
     */
    fun completedNames(names: Collection<String>): Set<String> =
        names.filterTo(mutableSetOf()) { !DownloadScratch.isIncompleteName(it) }
}
