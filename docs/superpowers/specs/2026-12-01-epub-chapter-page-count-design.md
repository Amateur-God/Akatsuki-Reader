# EPUB chapter page count in the status line

**Date:** 2026-12-01
**Status:** Implemented; focused offline checks passed
**Issue:** PineappleTwilight/hyoukan#122

## Goal

Add the active EPUB section's reflowed screen-page progress to the existing novel status line. When **Chapter** and **Page count** are enabled, the line renders values such as `Chapter 43 (1/11)`, matching the Moon+ Reader reference. The count describes the section on screen, not the whole-book progress indicator and not the EPUB's spine-document index.

## Approved decisions

- Extend the existing `NovelStatusLine` and its Compose overlay; do not add a second EPUB-only overlay.
- Preserve all existing status-line defaults and explicit user choices. The new field is opt-in like the existing fields, and the existing position and menu-independent visibility controls apply to it.
- Support continuous, paged, and double-page layouts. Use rendered geometry, never character length or spine position, to determine the displayed page count.
- Keep page calculation and formatting in Android-free Kotlin so the offline harness and unit tests can assert them.
- Do not change reading-position persistence, whole-book progress, source APIs, or extension ABI.

## Page model

Add a pure `NovelChapterPage` value containing one-based `current` and positive `total` values. Its shared fraction-based calculation clamps non-finite and out-of-range fractions safely, keeps the current page within `1..total`, and treats a one-page section as `1/1`.

`NovelWebViewer` exposes nullable Compose state for the current section's page value. It is null while no laid-out section has answered, so the status line omits the field rather than displaying a fabricated `0/0` or `1/1`.

### Paged and double-page modes

The existing `KmkPaged` bridge already measures the number of screens and reports the current zero-based screen. Reuse those measurements:

- `onPagedSetup` publishes `PagedLayout.screens` as the total.
- `PagedTurn.fraction` already identifies the exact screen; the shared fraction-to-page calculation converts it to one-based progress.
- A typography resettle parses and publishes the new screen total, while the existing fraction preserves the reader's place across reflow. Turns also publish their returned total as a fallback.
- The bridge reports every measurement through an epoch-guarded `KmkChapterPage` JavaScript interface, covering automatic font and viewport reflows that have no host turn. Calls hop to the main thread before composing state changes.
- Seeks, restored positions, and contents anchors update through the same fraction state. The paged contents-anchor callback must also publish its fraction to `scrollFraction`, keeping the status line and navigator synchronized.

Double-page mode needs no separate formula: the bridge's `screens` already counts two-column screens rather than individual columns.

### Continuous mode

Extend `NovelContinuous.PROBE` with two values derived from the active `kmk-seg` marker:

- `n`: `max(1, ceil(segmentHeight / viewportHeight))`;
- `pf`: the clamped ratio `(scrollY - segmentTop) / max(0, segmentHeight - viewportHeight)`, using zero when there is no scrollable range.

Keep the existing `f` fraction unchanged for reading-position persistence and whole-book progress. `pf` is only display geometry: unlike `f`, it reaches one at the bottom of a scrollable section, allowing the last virtual page to be displayed.

Parse `n` and `pf` through the pure page model and calculate `current = 1 + round(pf * (n - 1))`, clamped to `1..n`. Appending, prepending, and trimming other segments does not change the active segment's own page count. No whole-book scan is introduced.

The same measurement function is shared verbatim with `PAGE_STATUS_SCRIPT`, which re-publishes after late fonts, image decoding, and viewport resize through the epoch-guarded host. This prevents the shorter initial page total from lingering until the first scroll. Live typography swaps and continuous slider seeks also trigger a final probe, so the page display settles on the document's actual position and geometry.

## Status-line formatting and settings

Append `PAGE` to `NovelStatusLine.Field` without reordering existing enum entries; stored ordinal preferences therefore remain compatible.

Extend `NovelStatusLine.format` with an optional `NovelChapterPage`:

- Chapter + Page: `Chapter 43 (1/11)`;
- Page only: `1/11`;
- Chapter only or missing page geometry: `Chapter 43`;
- no enabled values: an empty line.

The field renders beside the existing chapter value while the fixed order of time, progress, chapter, and battery remains unchanged. `NovelStatusLineOverlay` accepts the nullable page value and passes it to the pure formatter. `ReaderActivity` supplies the viewer's current section page.

Add a **Page count** chip to the existing Reading appearance status-line fields. Add only the base-locale Komikku string in `i18n-kmk`; do not edit translations or shared Mihon/SY resources.

## Error and boundary behavior

- Before layout, or when a script cannot answer, omit only the page field; other enabled status fields continue to render.
- Empty and shorter-than-viewport sections show `1/1` once measured.
- First, middle, last, and partial final pages remain clamped and one-based.
- NaN, infinities, malformed JSON, missing fields, and non-positive totals cannot crash formatting or produce invalid output.
- Existing stored field ordinals, including Battery, retain their meaning.
- Changing typography updates the paged total after reflow; continuous counts refresh on the existing post-layout and scroll probes.
- Manga readers and the whole-EPUB top indicator are unchanged.

## Testing

Add `NovelChapterPageTest`, `NovelStatusLineTest`, and `NovelPageLayoutTest` under the app's novel-viewer unit tests, following the repository's concurrent JUnit/Kotest conventions. Cover:

- one, first, middle, last, and partial-page calculations;
- fraction rounding and clamping, including NaN and infinities;
- malformed/missing continuous probe values;
- combined chapter/page formatting, page-only and chapter-only output, missing values, fixed field order, and empty fields;
- stored-ordinal compatibility and unknown-ordinal handling.

Extend `PlainTextHarness` with the same user-visible formatting and ordinal cases, and the paged/document harness coverage with continuous probe fields and resettle parsing. Run the focused offline syntax checks and relevant existing harnesses. Do not run Gradle unless the programmer explicitly requests it.

Manual device verification should cover all three page modes, short and illustrated sections, restored positions, contents anchors, slider seeks, typography changes, rotation, menu-independent visibility, and combinations with the other status fields. The repository has no Compose reader UI test harness for automating those cases.

## Documentation and release notes

Update the novel-reader section of `app/src/main/java/eu/kanade/tachiyomi/ui/reader/AGENTS.md` with the page-count semantics and its distinction from `scrollFraction` and whole-book progress. Add a user-facing **New** entry to `RELEASE_NOTES.md`.

## Rejected approaches

- **Spine-document index:** does not match the reference's reflowed `1/11` screen pages.
- **Character percentage disguised as pages:** produces unstable or unreachable page numbers and confuses persistence with rendered geometry.
- **Separate always-on EPUB overlay:** duplicates the existing status-line UI, placement, and visibility settings.
- **Default-on status line:** would override the approved choice to preserve current opt-in behavior.
