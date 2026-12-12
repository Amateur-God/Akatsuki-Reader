# Chunked continuous-reader page entry animations

Date: 2026-12-12
Status: approved by the programmer (chat)

## Goal

Add four continuous-strip page entry animations beside the existing whole-page
styles (`CONNECTED_TILE`, `FADE_IN`, `GROW_IN`, `SLIDE_SIDE`):

- **Tiles** - every row of the page slides up from below and snaps onto the row
  above it, top to bottom.
- **Jigsaw** - each row is three interlocking chunks. The first chunk of a row
  slides up from below; the other two slide in from the right and snap onto the
  previous chunk. Rows continue downward.
- **Assembler** - like Jigsaw but per tile: first tile of a row from below, the
  rest from the right. The most draw-call heavy style.
- **Masonry** - offset columns of varied block heights; every block slides up
  and snaps onto the block above it.

They join the existing single-choice setting `pref_page_entry_animation`, so no
key migration and no new preference.

## Pure model (renderer library, Android-free)

New types beside `PageEntryMotion`:

- `PageEntryRect` - a rectangle in page fractions.
- `PageEntryOrigin` - `FROM_BOTTOM` or `FROM_RIGHT`.
- `PageEntryChunk` - a shape (one or more disjoint rects that move together),
  its origin, and its start/span on the 0..1 progress axis.
- `pageEntryChunks(animation, seed, pageWidth, pageHeight)` - deterministic
  layout. The seed is the page's identity hash at the call site, so the same
  page keeps its pieces across frames and different pages differ.
- `chunkEntryFrame(chunk, progress)` - one eased slide plus a fast alpha ramp,
  expressed in the existing `PageEntryFrame` (page-fraction offsets).
- `pageEntryIsChunked(animation)` and `pageEntryDurationMs(animation)` -
  chunked styles run longer (420 ms, Assembler 480 ms) because pieces stagger.

Layouts are capped (~48 chunks) so a very tall webtoon page grows piece size
instead of draw calls.

## Rendering (renderer library)

In the continuous snapshot's per-page draw:

- A chunked style during entry suppresses the static tile cache exactly as the
  whole-page entry does today.
- Each chunk rect draws only its own source region (`renderFast(src = ...)`),
  once per image (spread sides walk through `forEachImage`). Disjoint pieces
  never double-blend, and total pixel work stays comparable to one full draw.
- The per-image placement is solved so the chunk's source centre lands on its
  animated target: `target = desired - imageScale * (partCentre - imageCentre)`.
- The alpha ramp is a per-chunk veil over the chunk's transformed rect, using
  the page's background colour; the page-level veil is skipped for chunked
  styles.
- Compose/placeholder pages keep the existing whole-page fallback.
- At progress 1 every chunk is the identity, so the settled frame is exactly
  today's ordinary draw.

## App integration

- `WebGpuPageEntrySetting.pageEntryAnimationOf` maps `TILES`, `JIGSAW`,
  `ASSEMBLER`, `MASONRY`; unknown values keep the default.
- `GeneralSettingsPage` lists them, with KMR strings in `i18n-kmk` base only.
- `RELEASE_NOTES.md` gets a user-facing entry.

## Verification

- Renderer JUnit tests: pieces exactly tile the page with no overlap; layout is
  deterministic per seed; stagger order and endpoints; every chunk settles at
  identity; bounds and monotonicity.
- Offline compile: `scripts/kotlinc-check/check-renderer.sh`, plus the app-side
  `scripts/kotlinc-check/check.sh` for changed app files.
- A real `scripts/bugsanitizer/run.sh` build and on-device verification are
  requested from the programmer when the code is ready.
