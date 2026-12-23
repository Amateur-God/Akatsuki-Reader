package tachiyomi.domain.chapter.service

import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

// AK -->
/**
 * A rule pinning one scanlator over a span of chapter numbers, stored encoded as
 * "from:to:scanlator" inside [tachiyomi.domain.manga.model.Manga.scanlatorRangeRules].
 */
data class ScanlatorRangeRule(
    val from: Double,
    val to: Double,
    val scanlator: String,
) {
    fun covers(chapterNumber: Double): Boolean = chapterNumber >= from && chapterNumber <= to
}

fun encodeScanlatorRangeRule(rule: ScanlatorRangeRule): String = "${rule.from}:${rule.to}:${rule.scanlator}"

fun parseScanlatorRangeRule(raw: String): ScanlatorRangeRule? {
    val parts = raw.split(':', limit = 3)
    if (parts.size != 3) return null
    val from = parts[0].toDoubleOrNull() ?: return null
    val to = parts[1].toDoubleOrNull() ?: return null
    if (from > to) return null
    return ScanlatorRangeRule(from, to, parts[2])
}

/**
 * Smart merge: keeps one chapter per chapter number, preferring scanlators in
 * [priority] order (unknown scanlators sort last, stable by original order).
 * Chapters whose "number@scanlator" key is in [blacklisted] are skipped for
 * that number; a number with no remaining candidates is hidden entirely.
 * Chapters without a positive number are never deduplicated.
 *
 * Which candidate wins a number, in order (Akatsuki order, chosen by the user; Hyoukan put the range rule first):
 * 1. one the reader has read any of, then one read completely (a split run can be part read);
 * 2. one with a bookmark;
 * 3. the scanlator of the last [rangeRules] entry covering the number;
 * 4. [priority] order.
 * Reading progress comes first so the merge never swaps a chapter already read for another group's unread copy.
 * Range rules and priority only choose among candidates the reader has not touched.
 *
 * Split chapters (Akatsuki): one scanlator may release chapter 31 whole while another
 * splits it into 31.1, 31.2, ... Such a run of parts competes with the whole chapter as
 * one candidate, and either the whole chapter or the complete run is kept, never a mix.
 * See [splitPartRuns] for what counts as a run; anything else with a fractional number,
 * an author's note numbered 31.5 for instance, stays a chapter of its own. [countVisibleChapters] counts such a run
 * as one chapter.
 *
 * Internal rather than private because its own tests drive it: several cases are about
 * which upload wins one number while every other candidate is still a candidate, and
 * [applyScanlatorVisibility] takes blacklisted chapters out of the list before it gets
 * here, so going through it would test a different question in those cases.
 */
internal fun List<Chapter>.applyScanlatorPriority(
    priority: List<String>,
    blacklistedChapters: Set<String>,
    rangeRules: List<String> = emptyList(),
): List<Chapter> {
    if (mergeLeavesListAsIs(priority, blacklistedChapters, rangeRules)) return this

    val rules = rangeRules.mapNotNull(::parseScanlatorRangeRule)
    val candidates = filter { it.chapterNumber > 0.0 && !isChapterBlacklisted(it, blacklistedChapters) }
    val runParts = splitPartRuns(candidates)

    val chosenIds = candidates
        .groupBy { runParts[it.id] ?: it.hundredths() }
        .values
        .flatMap { sameUnit ->
            val unitNumber = (runParts[sameUnit.first().id] ?: sameUnit.first().hundredths()) / HUNDREDTHS.toDouble()
            val preferredScanlator = rules.lastOrNull { it.covers(unitNumber) }?.scanlator
            // A candidate is one upload, or one scanlator's complete run of parts
            val representations = sameUnit.filter { it.id !in runParts }.map { listOf(it) } +
                sameUnit.filter { it.id in runParts }.groupBy { it.scanlator }.values
            representations
                .minWithOrNull(
                    compareBy<List<Chapter>> { uploads ->
                        if (uploads.any { it.read }) 0 else 1
                    }.thenBy { uploads ->
                        if (uploads.all { it.read }) 0 else 1
                    }.thenBy { uploads ->
                        if (uploads.any { it.bookmark }) 0 else 1
                    }.thenBy { uploads ->
                        // Names compared trimmed, as deriveScanlatorPriority and the priority screen list them
                        if (uploads.first().scanlator?.trim() == preferredScanlator?.trim()) 0 else 1
                    }.thenBy { uploads ->
                        priority.indexOfFirst { it.trim() == uploads.first().scanlator?.trim() }
                            .takeIf { it != -1 }
                            ?: Int.MAX_VALUE
                    },
                )
                .orEmpty()
                .map { it.id }
        }
        .toSet()

    return filter { it.chapterNumber <= 0.0 || it.id in chosenIds }
}

/**
 * Nothing to merge by: no priority (saved or derived), no blacklist and no range rules. [applyScanlatorPriority] then
 * returns the list unchanged, and [countVisibleChapters] counts every upload, so both decide it here.
 */
private fun mergeLeavesListAsIs(
    priority: List<String>,
    blacklistedChapters: Collection<String>,
    rangeRules: List<String>,
): Boolean = priority.isEmpty() && blacklistedChapters.isEmpty() && rangeRules.isEmpty()

private const val HUNDREDTHS = 100L

/** The chapter number in hundredths, the unit blacklist keys and the merge compare numbers in. */
fun Chapter.hundredths(): Long = Math.round(chapterNumber * HUNDREDTHS)

private val VOLUME = Regex("""\bvol(?:ume)?[ .]{0,2}(\d+)""", RegexOption.IGNORE_CASE)
private val SEASON = Regex("""\b(?:season[ .]{0,2}|s)(\d+)""", RegexOption.IGNORE_CASE)

/**
 * Whether the numbering starts over with a volume or season: one scanlator has the same number under two of them, as in
 * "Vol.1 Ch.1" and "Vol.2 Ch.1". The number then doesn't say which chapter it is, so nothing may be merged by it.
 */
private fun List<Chapter>.numberingRestarts(): Boolean =
    filter { it.chapterNumber > 0.0 }
        .groupBy { it.scanlator?.trim() to it.hundredths() }
        .values
        .any { uploads ->
            uploads.size > 1 && listOf(VOLUME, SEASON).any { label ->
                uploads.mapNotNull { label.find(it.name)?.groupValues?.get(1)?.trimStart('0') }.distinct().size > 1
            }
        }

/**
 * Finds the uploads that are parts of a split chapter, mapped to the whole chapter they stand for (in hundredths).
 *
 * A scanlator's uploads N.1, N.2, ... N.k form a run when all of these hold:
 * - the numbers are consecutive tenths from N.1, and there are at least two (N.1 and N.2);
 * - the same scanlator has no whole N, since its own N.x are then extras, not parts;
 * - another scanlator has a whole N, since without one there is nothing to merge against and the parts are simply
 *   the chapter.
 *
 * Only the consecutive run counts: with N.1, N.2 and N.5, the N.5 stays a chapter of its own.
 */
private fun splitPartRuns(chapters: List<Chapter>): Map<Long, Long> {
    val wholesByNumber = chapters
        .filter { it.hundredths() % HUNDREDTHS == 0L }
        .groupBy { it.hundredths() }
    val result = HashMap<Long, Long>()
    chapters
        .filter { it.hundredths() % HUNDREDTHS != 0L && it.hundredths() % TENTHS == 0L }
        .groupBy { it.scanlator to it.hundredths() / HUNDREDTHS }
        .forEach { (key, parts) ->
            val (scanlator, whole) = key
            val wholeHundredths = whole * HUNDREDTHS
            val wholes = wholesByNumber[wholeHundredths].orEmpty()
            if (wholes.any { it.scanlator == scanlator } || wholes.none { it.scanlator != scanlator }) return@forEach
            val present = parts.map { (it.hundredths() % HUNDREDTHS) / TENTHS }.toSet()
            val run = (1L..9L).takeWhile { it in present }.size
            if (run < 2) return@forEach
            parts
                .filter { (it.hundredths() % HUNDREDTHS) / TENTHS <= run }
                .forEach { result[it.id] = wholeHundredths }
        }
    return result
}

private const val TENTHS = 10L

/**
 * The one entry point every surface uses to decide which of a manga's chapters are visible.
 *
 * Four surfaces need this answer - the details list, the library's continue-reading pick, the
 * reader's chapter sheet and the History tab's resume - and they used to each re-implement it with
 * a slightly different gate. That drift had already caused the reader to disagree with the details
 * screen about which chapters exist, and the History tab to resume a chapter the details list
 * hides. The rules live here once, in domain, and the callers only choose *when* to ask.
 *
 * Two things are decided, in order:
 *
 * 1. Blacklisted chapters are removed, always. Blacklisting is a reading preference in its own
 *    right, so it must not be bundled behind the merge toggle: turning that off has to un-merge
 *    chapters, never un-hide ones the user deliberately removed.
 * 2. When [mergeEnabled], each chapter number is collapsed to a single upload. Which upload wins is
 *    [priority], and when the user has never set one, [deriveScanlatorPriority] ranks the scanlators
 *    present in this very list. That is what makes the behaviour work on a manga nobody has
 *    configured: before, an empty priority made the merge a no-op and every scanlator stayed
 *    visible, so a series with three groups of the same chapter read as three times as long.
 *
 * Merging is per chapter *number*, not per scanlator, so a series where one group published 1-50
 * and another 51-100 keeps all of it - the primary wins the numbers it has and the other covers
 * the rest. Chapters with no usable number are never deduplicated, since there is nothing to
 * deduplicate them against. Neither is a series whose numbering starts over ([numberingRestarts]).
 *
 * [mergeEnabled] is the global user switch. Passing a non-empty [priority] alone does not force a
 * merge, so the toggle can always turn this off. It is passed in rather than read here because
 * this lives in domain: the caller already has the preference, and an interactor that has to go
 * looking for it is one more thing that can answer a different question than the surface asking.
 *
 * [alwaysVisibleChapterId] is for the reader, which owns exactly one chapter that must not be
 * filtered away: the one open right now. It survives both steps - it stays in the list even when it
 * is blacklisted, and if the merge picks a different upload for its number the result falls back
 * to the unmerged list so prev/next still works and the reader's `chapterList.first { it.id == ... }`
 * lookup cannot throw. Every *other* chapter stays subject to the blacklist in that case.
 *
 * [chapterFlags] carries the series' bookmark filter ([Manga.CHAPTER_SHOW_BOOKMARKED] or
 * [Manga.CHAPTER_SHOW_NOT_BOOKMARKED]), applied last. Komikku applies it in the chapter queries (applyFilter), but the
 * merge has to see a number's bookmarked upload before it is filtered out, or it would pick another scanlator's copy
 * instead, so the queries leave it to this function. After a merge it filters what [countVisibleChapters] counts as
 * one chapter: a run of split parts shows whole when any part is bookmarked, and hides whole under "not bookmarked",
 * so the list and the badges agree.
 */
fun List<Chapter>.applyScanlatorVisibility(
    priority: List<String>,
    blacklistedChapters: Collection<String>,
    rangeRules: List<String> = emptyList(),
    mergeEnabled: Boolean,
    alwaysVisibleChapterId: Long? = null,
    chapterFlags: Long = 0L,
): List<Chapter> {
    val visible = if (blacklistedChapters.isEmpty()) {
        this
    } else {
        filterNot { it.id != alwaysVisibleChapterId && isChapterBlacklisted(it, blacklistedChapters) }
    }
    if (!mergeEnabled || numberingRestarts()) return visible.applyBookmarkFilter(chapterFlags, alwaysVisibleChapterId)

    val merged = visible.applyScanlatorPriority(
        priority = effectivePriority(visible, priority),
        blacklistedChapters = blacklistedChapters.toSet(),
        rangeRules = rangeRules,
    )
    if (alwaysVisibleChapterId != null && merged.none { it.id == alwaysVisibleChapterId }) {
        // The unmerged fallback has no merge units, so it filters upload by upload
        return visible.applyBookmarkFilter(chapterFlags, alwaysVisibleChapterId)
    }
    if (!chapterFlags.hasBookmarkFilter()) return merged
    val units = mergeUnits(merged, priority, blacklistedChapters, rangeRules)
        ?: return merged.applyBookmarkFilter(chapterFlags, alwaysVisibleChapterId)
    val bookmarkedUnits = merged.filter { it.bookmark }.mapTo(HashSet()) { units.getValue(it.id) }
    return merged.filter {
        it.id == alwaysVisibleChapterId || chapterFlags.passesBookmarkFilter(units.getValue(it.id) in bookmarkedUnits)
    }
}

private fun Long.hasBookmarkFilter(): Boolean =
    this and (Manga.CHAPTER_SHOW_NOT_BOOKMARKED or Manga.CHAPTER_SHOW_BOOKMARKED) != 0L

private fun Long.passesBookmarkFilter(bookmarked: Boolean): Boolean {
    val hideBookmarked = this and Manga.CHAPTER_SHOW_NOT_BOOKMARKED != 0L
    val onlyBookmarked = this and Manga.CHAPTER_SHOW_BOOKMARKED != 0L
    return (!hideBookmarked || !bookmarked) && (!onlyBookmarked || bookmarked)
}

/**
 * The series' bookmark filter ([Manga.CHAPTER_SHOW_BOOKMARKED] or [Manga.CHAPTER_SHOW_NOT_BOOKMARKED] in
 * [chapterFlags]) upload by upload, for lists the merge doesn't apply to (the chapter queries no longer apply it, see
 * [applyScanlatorVisibility], which applies it itself). [alwaysVisibleChapterId] is the reader's open chapter.
 */
fun List<Chapter>.applyBookmarkFilter(chapterFlags: Long, alwaysVisibleChapterId: Long? = null): List<Chapter> {
    if (!chapterFlags.hasBookmarkFilter()) return this
    return filter { it.id == alwaysVisibleChapterId || chapterFlags.passesBookmarkFilter(it.bookmark) }
}

/** The saved [priority], or when there is none the order [deriveScanlatorPriority] reads from [visible]. */
private fun effectivePriority(visible: List<Chapter>, priority: List<String>): List<String> =
    priority.ifEmpty { visible.deriveScanlatorPriority() }

/** One series' chapter counts, for the library and history badges. */
data class ChapterCounts(
    val total: Long,
    val read: Long,
    val bookmarked: Long,
    val bookmarkedRead: Long,
)

/**
 * Counts the chapter list [applyScanlatorVisibility] gives for the same arguments, before the bookmark filter:
 * LibraryManga.unreadCount and historyView apply that filter to these numbers, using the bookmark counts.
 *
 * With the merge, or with a blacklist, each chapter counts once, except a scanlator's run of split parts
 * ([splitPartRuns]): the list shows the parts, but they stand for one chapter, which is read when every part is read
 * and bookmarked when any part is. With nothing to merge by, every upload counts, as the list shows them all.
 * Unnumbered chapters are never merged, so each counts once.
 *
 * The stored counts (series_counts, kept current by RefreshSeriesCounts) come from here, so the badges follow
 * the list by construction. scanlator-merge-parity.json holds the expected numbers.
 */
fun List<Chapter>.countVisibleChapters(
    priority: List<String>,
    blacklistedChapters: Collection<String>,
    rangeRules: List<String> = emptyList(),
    mergeEnabled: Boolean,
): ChapterCounts {
    val visible = applyScanlatorVisibility(priority, blacklistedChapters, rangeRules, mergeEnabled)
    if (!mergeEnabled || numberingRestarts()) return visible.countEach()
    val unitOf = mergeUnits(visible, priority, blacklistedChapters, rangeRules) ?: return visible.countEach()
    val units = visible.groupBy { unitOf.getValue(it.id) }.values
    return ChapterCounts(
        total = units.size.toLong(),
        read = units.count { unit -> unit.all { it.read } }.toLong(),
        bookmarked = units.count { unit -> unit.any { it.bookmark } }.toLong(),
        bookmarkedRead = units.count { unit -> unit.all { it.read } && unit.any { it.bookmark } }.toLong(),
    )
}

/** What [countVisibleChapters] counts once: a chapter number in hundredths, or one unnumbered chapter by id. */
private data class UnitKey(val value: Long, val unnumbered: Boolean = false)

/**
 * The unit each chapter of [merged] (this list after [applyScanlatorVisibility] merged it) counts as, by chapter id, or
 * null when there is nothing to merge by and every upload is a unit of its own.
 */
private fun List<Chapter>.mergeUnits(
    merged: List<Chapter>,
    priority: List<String>,
    blacklistedChapters: Collection<String>,
    rangeRules: List<String>,
): Map<Long, UnitKey>? {
    val unblacklisted = if (blacklistedChapters.isEmpty()) {
        this
    } else {
        filterNot { isChapterBlacklisted(it, blacklistedChapters) }
    }
    if (mergeLeavesListAsIs(effectivePriority(unblacklisted, priority), blacklistedChapters, rangeRules)) return null
    val runParts = splitPartRuns(unblacklisted.filter { it.chapterNumber > 0.0 })
    return merged.associate {
        it.id to if (it.chapterNumber <= 0.0) UnitKey(it.id, unnumbered = true) else UnitKey(runParts[it.id] ?: it.hundredths())
    }
}

private fun List<Chapter>.countEach() = ChapterCounts(
    total = size.toLong(),
    read = count { it.read }.toLong(),
    bookmarked = count { it.bookmark }.toLong(),
    bookmarkedRead = count { it.read && it.bookmark }.toLong(),
)

/**
 * Ranks the scanlators present in this list from best to worst, for use as an implicit
 * [applyScanlatorPriority] order. Best means "covers the most of the story", not "published the
 * most files".
 *
 * Ranking key, in order:
 *
 * 1. **Longest unbroken run of whole chapters.** This is the main signal and it is deliberately
 *    ahead of raw count, because it is what a reader actually cares about. A group holding
 *    1-100 plus a stray 105 has 101 chapters to one group's 100, but the other group is the
 *    better source: it has no hole in the middle. Ranking by count would hand the series to the
 *    group with the gap.
 * 2. **Number of distinct recognised chapter numbers**, including half-chapters. A group that
 *    additionally ships 0.5 or an omake edge is more complete than one that does not, and this
 *    catches that without letting half-chapter noise break the run measurement above.
 * 3. **Total chapters**, which only separates groups that look identical by coverage - a group that
 *    re-uploads the same numbers under different names.
 * 4. **Name**, case-insensitively, so the order is stable across openings. Without this the merge
 *    could pick a different winner for the same chapter between two runs purely on hash order, and
 *    a series would appear to swap upload at random.
 *
 * Numbers are compared in tenths of a chapter, the same unit the scanlator coverage readout uses,
 * so float noise from source parsing neither breaks a run nor changes the ranking.
 *
 * Only chapters with a positive, recognised number are counted; a nameless chapter belongs to no
 * scanlator and chapters with no number cannot be ranked. A group whose numbers are all half-steps
 * therefore scores zero on the run and is separated by the later keys rather than being dropped.
 */
fun List<Chapter>.deriveScanlatorPriority(): List<String> {
    val ranks = groupBy { it.scanlator?.trim().orEmpty() }
        .filterKeys { it.isNotEmpty() }
        .map { (scanlator, chapters) -> scanlator to ScanlatorRank.of(chapters) }

    return ranks
        .sortedWith(
            compareByDescending<Pair<String, ScanlatorRank>> { it.second.longestWholeRun }
                .thenByDescending { it.second.distinctNumbers }
                .thenByDescending { it.second.chapterCount }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.first }
                .thenBy { it.first },
        )
        .map { it.first }
}

/**
 * How completely one scanlator covers a series. See [deriveScanlatorPriority] for why each field
 * is measured, and why they are consulted in that order.
 */
private class ScanlatorRank private constructor(
    val longestWholeRun: Int,
    val distinctNumbers: Int,
    val chapterCount: Int,
) {
    companion object {
        fun of(chapters: List<Chapter>): ScanlatorRank {
            val tenths = chapters
                .filter { it.chapterNumber > 0.0 }
                .map { Math.round(it.chapterNumber * TENTHS) }
                .filter { it > 0L }
                .distinct()

            return ScanlatorRank(
                longestWholeRun = tenths.longestRun { it % TENTHS == 0L },
                distinctNumbers = tenths.size,
                chapterCount = chapters.size,
            )
        }

        /**
         * Length of the longest run of whole chapters stepping by one chapter. Half-chapters are
         * excluded rather than treated as breaks: `1, 2, 0.5, 3` is a complete 1-3 with an extra,
         * not two fragments, and counting the extra as a gap would rank it below `1, 2`.
         */
        private fun Collection<Long>.longestRun(isWhole: (Long) -> Boolean): Int {
            val whole = filter(isWhole).sorted()
            var longest = 0
            var current = 0
            var previous = 0L
            whole.forEach { value ->
                current = if (current > 0 && value == previous + TENTHS) current + 1 else 1
                previous = value
                if (current > longest) longest = current
            }
            return longest
        }
    }
}
// AK <--
