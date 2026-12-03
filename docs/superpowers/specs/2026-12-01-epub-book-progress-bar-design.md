# EPUB whole-book progress bar

**Date:** 2026-12-01
**Status:** Implemented; offline checks passed

## Goal

Add a read-only horizontal indicator at the top of the EPUB reader that reports progress through the entire open EPUB entry. It must remain visible while reading and while the reader controls are open, show a numeric percentage, and have an immediately applied visibility toggle.

The existing bottom navigator remains unchanged: it is document-scoped and seekable. The new top indicator is whole-entry-scoped and never seeks.

## Approved decisions

- Use a book-only Jetpack Compose indicator in the reader chrome, not markup injected into each EPUB document.
- Show the indicator for the open EPUB only, from its first spine document through its last. It does not aggregate other library entries or volumes.
- Default the preference to on so the feature is discoverable.
- Apply preference changes immediately through Compose collection. Do not include this preference in the typography flow, because showing or hiding chrome must not reapply CSS or reflow the book.
- Do not eagerly read every incremental EPUB document merely to calculate progress.

## Progress model

An EPUB is one library chapter whose `ReaderPage` items are spine documents. Therefore `NovelProgress.chapterPercent` is the applicable existing character-weighted calculation; `NovelProgress.bookPercent` aggregates library chapters and is not the calculation for this indicator.

`TextPageLoader.documentLengths()` is complete for eager text sources but sparse for incremental EPUBs: unread documents have length zero. Passing that sparse list directly to `chapterPercent` would treat the first loaded document as most or all of the book and would move the denominator as more documents load.

The viewer will choose one stable weighting mode before the first usable progress publication (a pages-null chapter publication may arrive first):

1. **Character weighting** when the initial length list is complete and every document has a positive measured length. Use `NovelProgress.chapterPercent` unchanged.
2. **Spine-position weighting** otherwise. Add a pure `NovelProgress.documentPercent` helper that calculates `(documentIndex + fractionInDocument) / documentCount`, rounded and clamped to `0..100`.

The mode remains fixed for that viewer/chapter session. Incremental loading can therefore never change the weighting mode or make the percentage jump because another document became available. Empty input and invalid indexes follow the existing progress helpers' clamped behavior.

Add `bookProgressPercent: Int?` as Compose state on `NovelWebViewer`, initially null so there is no false 0% display before a document is available. Expose `TextPageLoader.isEpub` by combining the existing `EpubArchiveSource` marker with loaded HTML document kinds, so local, downloaded, and Komga EPUBs are covered without changing the source API while local plain-text books stay excluded. Non-EPUB text chapters leave the percentage null. A single helper will construct a `NovelProgress.Position` from the current page and fraction and publish the appropriate whole-entry percentage.

Update it on every existing reading-position path:

- initial document render, using the requested or restored fraction when known;
- continuous-window probe reports, using the probe's page and fraction;
- paged and double-page turn reports;
- top/bottom-slider seeks and paged seek completion;
- restored or explicitly requested fractions;
- chapter assignment/reset.

An in-flight continuous probe must not overwrite the indicator while a fraction drag is active. No `ReaderViewModel.State`, general `Viewer`, source API, or extension ABI change is needed.

## UI structure

Add a small `NovelBookProgressIndicator` composable beside the reader app-bar components. It contains:

- a full-width, read-only Material 3 `LinearProgressIndicator` weighted to fill the available row;
- a numeric whole-percentage label;
- a compact fixed height and status-bar padding;
- colors derived from the book's effective background, using the existing `NovelTypography.contrastingForeground` policy, with Material theme fallbacks.

It has no click, drag, or pointer-input handlers.

`ReaderAppBars` receives nullable novel-only progress parameters. When non-null, it renders the indicator in its root column before the top bar's `AnimatedVisibility`. This provides both required states:

- controls hidden: the indicator remains above the weighted middle spacer;
- controls shown: the ordinary top bar appears beneath the still-visible indicator.

The top app bar must not apply the status-bar inset a second time when the indicator is present. Consume the status-bar insets for that animated top-bar branch only; manga and indicator-less behavior remains unchanged.

`ReaderActivity.AppBars` collects the preference and passes a non-null percentage only for an EPUB chapter with the toggle enabled. The same condition supplies the top-content offset to the existing status-line overlay when its position is `TOP`, preventing the two overlays from occupying the same pixels. No WebView resizing, CSS margin change, or pagination change is required. The preference remains available in the global book-reading settings and in the text-reader settings tab; it takes effect whenever an EPUB is open.

## Preference and strings

Add `SHOW_BOOK_PROGRESS` to `NovelTypographySettingKeys`, with key `pref_novel_show_book_progress` and default `true`, and register it in `NovelTypographySettingKeys.all`.

Expose `showBookProgress: Preference<Boolean>` from `NovelTypographyPreferences`. Add a **Show whole-book progress** `CheckboxItem` at the start of the Reading appearance tab's status-line section. Add only base-locale Komikku strings under `i18n-kmk`; no shared Mihon or SY string changes.

The preference is collected directly by the reader composition and settings row. It is deliberately absent from `NovelTypographyPreferences.changes()`.

## Error and boundary behavior

- Before the first usable document, the indicator is absent rather than claiming 0%.
- An empty document list produces no indicator.
- Fractions and percentages remain clamped to `0..100`.
- Incremental EPUBs use stable spine weighting for the whole session; no background full-book scan is introduced.
- Switching the toggle off removes the indicator and its inset/status-line offset immediately; switching it on restores the current value without reopening the book.
- Manga readers receive null progress and retain their existing layout and insets.

## Testing

Extend the pure progress coverage with unit tests and the offline typography harness for:

- first-, middle-, and last-document spine percentages;
- fractional progress within a document;
- rounding and clamping;
- empty and zero-count inputs;
- out-of-range document indexes;
- preservation of the existing character-weighted calculation.

Extend `NovelTypographyPreferencesTest` and `NovelPreferenceHarness` to verify the default-on value, persistence, and live change emission. The loader gains only a read-only EPUB marker and no loading behavior changes, so the approved design does not add a document-indexing test suite.

Run `scripts/kotlinc-check/check.sh` on changed Kotlin files and the relevant offline harnesses. Do not run a Gradle build unless the programmer explicitly requests one.

Manual device verification should cover continuous, paged, and double-page modes; restored positions; menu-independent visibility; immediate toggling; coexistence with a top status line; and unchanged center/edge/long-press WebView gestures. The repository has no existing Compose reader UI test harness for automating those checks.

## Documentation and release notes

Update the novel-reader section of `app/src/main/java/eu/kanade/tachiyomi/ui/reader/AGENTS.md` with the new indicator, its weighting rule, and its preference flow. Add a user-facing **New** entry to `RELEASE_NOTES.md`.

## Rejected approaches

- **Inject the indicator into every EPUB document:** requires script and style injection, live JavaScript updates, and extra tap/accessibility handling across every page mode.
- **Reuse `scrollFraction`:** that value describes the active spine document, not the whole EPUB.
- **Scan every incremental document to obtain lengths:** adds whole-book I/O to a small UI feature and either delays the percentage or introduces a visible correction when the scan completes.
- **Reuse the seekable bottom slider:** conflates document seeking with whole-entry reporting and violates the read-only requirement.
