import eu.kanade.tachiyomi.ui.manga.chaptersForDisplay
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.scanlatorBlacklistKey
import tachiyomi.domain.manga.model.Manga

/**
 * Issue #153: opening a library entry must apply smart scanlator merge immediately.
 *
 * The Android ViewModel cannot run on this plain JVM, so the two small state-assembly paths are
 * simulated below. The visibility decision itself is NOT copied: both fixed-path scenarios call
 * the real Manga.chaptersForDisplay, which calls the real domain blacklist/merge implementation.
 * The legacy path is the pre-fix behavior (raw uploads became the visible list and State.Success
 * kept its default empty allChapters). The fixed path mirrors the current initial snapshot.
 */
private data class InitialSnapshot(
    val visible: List<Chapter>,
    val allChapters: List<Chapter>,
    val needRefreshChapter: Boolean,
)

private fun legacyInitialSnapshot(rawChapters: List<Chapter>) = InitialSnapshot(
    visible = rawChapters,
    allChapters = emptyList(),
    needRefreshChapter = rawChapters.isEmpty(),
)

private fun fixedInitialSnapshot(
    manga: Manga,
    rawChapters: List<Chapter>,
    mergeEnabled: Boolean,
): InitialSnapshot {
    val visible = manga.chaptersForDisplay(rawChapters, mergeEnabled)
    return InitialSnapshot(
        visible = visible,
        allChapters = rawChapters,
        needRefreshChapter = rawChapters.isEmpty(),
    )
}

private var failures = 0
private var checks = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    checks++
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "ok:" else "FAIL:"} $name (expected=$expected actual=$actual)")
}

private fun checkIds(name: String, actual: List<Chapter>, expected: List<Long>) {
    check(name, actual.map { it.id }, expected)
}

private fun upload(id: Long, number: Double, scanlator: String, url: String) = Chapter.create().copy(
    id = id,
    mangaId = 1L,
    sourceOrder = id,
    chapterNumber = number,
    scanlator = scanlator,
    url = url,
    name = "Chapter $number ($scanlator)",
)

fun main() {
    val raw = listOf(
        upload(1L, 1.0, "Alpha", "/alpha/1"),
        upload(2L, 1.0, "Beta", "/beta/1"),
        upload(3L, 1.0, "Gamma", "/gamma/1"),
        upload(4L, 2.0, "Alpha", "/alpha/2"),
        upload(5L, 2.0, "Beta", "/beta/2"),
        upload(6L, 2.0, "Gamma", "/gamma/2"),
    )
    val rawIds = raw.map { it.id }
    val manga = Manga.create().copy(
        id = 1L,
        scanlatorPriority = listOf("Alpha", "Beta", "Gamma"),
        blacklistedChapters = listOf(
            // Broad key: every Alpha upload of chapter 1 is hidden.
            scanlatorBlacklistKey(1.0, "Alpha"),
            // Narrowed key: only this one Beta upload of chapter 2 is hidden.
            scanlatorBlacklistKey(2.0, "Beta", "/beta/2"),
        ),
    )

    // Enabled at open: the old path showed all six uploads; the fixed path applies both blacklist
    // entries and chooses Beta for chapter 1 (Alpha is blacklisted) and Alpha for chapter 2.
    val legacyEnabled = legacyInitialSnapshot(raw)
    val enabledAtOpen = fixedInitialSnapshot(manga, raw, mergeEnabled = true)
    checkIds("legacy enabled-at-open visibly listed every upload", legacyEnabled.visible, rawIds)
    checkIds("fixed enabled-at-open merges and blacklists immediately", enabledAtOpen.visible, listOf(2L, 4L))
    check(
        "legacy and fixed enabled-at-open visibility differ",
        legacyEnabled.visible.map { it.id } != enabledAtOpen.visible.map { it.id },
        true,
    )

    // Merge disabled still means blacklisted uploads are hidden; it does not mean raw == visible.
    val disabledAtOpen = fixedInitialSnapshot(manga, raw, mergeEnabled = false)
    checkIds(
        "disabled-at-open unmerges without reviving blacklist entries",
        disabledAtOpen.visible,
        listOf(2L, 3L, 4L, 6L),
    )

    // The scanlator controls need the pre-blacklist, pre-merge uploads. In particular the raw list
    // still contains both blacklisted ids and the duplicates hidden by the merge.
    checkIds("fixed initial state retains every raw upload for controls", enabledAtOpen.allChapters, rawIds)
    check(
        "raw controls retain all scanlator names",
        enabledAtOpen.allChapters.mapNotNull { it.scanlator }.toSet(),
        setOf("Alpha", "Beta", "Gamma"),
    )
    check(
        "raw controls retain blacklisted and merged-away uploads",
        enabledAtOpen.allChapters.map { it.id }.containsAll(listOf(1L, 3L, 5L, 6L)),
        true,
    )
    checkIds("legacy initial state had no raw list for controls", legacyEnabled.allChapters, emptyList())

    // Toggle using the raw list retained by the previous snapshot, then reopen in both preference
    // states. Reopening enabled must already equal the post-toggle-on list; no off/on cycle needed.
    val toggledOn = fixedInitialSnapshot(manga, disabledAtOpen.allChapters, mergeEnabled = true)
    checkIds("toggle on collapses duplicates from retained raw state", toggledOn.visible, listOf(2L, 4L))
    val toggledOffAgain = fixedInitialSnapshot(manga, toggledOn.allChapters, mergeEnabled = false)
    checkIds(
        "toggle off restores unmerged uploads from retained raw state",
        toggledOffAgain.visible,
        listOf(2L, 3L, 4L, 6L),
    )
    val reopenedEnabled = fixedInitialSnapshot(manga, raw, mergeEnabled = true)
    checkIds("reopen enabled needs no preference toggle", reopenedEnabled.visible, toggledOn.visible.map { it.id })
    val reopenedDisabled = fixedInitialSnapshot(manga, raw, mergeEnabled = false)
    checkIds(
        "reopen disabled preserves the unmerged blacklist-aware list",
        reopenedDisabled.visible,
        disabledAtOpen.visible.map { it.id },
    )

    // Refresh is based on whether the source returned anything, not whether visibility rules left
    // anything displayable. An entirely blacklisted result must not trigger a doomed refresh loop.
    val emptyRaw = fixedInitialSnapshot(manga, emptyList(), mergeEnabled = true)
    check("empty raw list requests a chapter refresh", emptyRaw.needRefreshChapter, true)
    checkIds("empty raw list stays empty for controls", emptyRaw.allChapters, emptyList())

    val fullyHidden = fixedInitialSnapshot(manga, listOf(raw.first()), mergeEnabled = true)
    checkIds("nonempty raw list can become visibly empty through blacklist", fullyHidden.visible, emptyList())
    checkIds("fully hidden result still retains its raw upload", fullyHidden.allChapters, listOf(1L))
    check("nonempty raw list does not request a refresh when fully hidden", fullyHidden.needRefreshChapter, false)
    check("ordinary nonempty raw list does not request a refresh", enabledAtOpen.needRefreshChapter, false)

    if (failures > 0) {
        println("FAIL: $failures of $checks MangaChapterVisibilityHarness checks failed")
        kotlin.system.exitProcess(1)
    }
    println("PASS: MangaChapterVisibilityHarness ($checks behavioral checks)")
}
