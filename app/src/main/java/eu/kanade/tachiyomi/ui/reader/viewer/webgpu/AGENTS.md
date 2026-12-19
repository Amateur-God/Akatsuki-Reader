# WebGPU reader — layered Mihon v60 port

Read this before changing the reader or renderer. The implementation is a compatibility layer over
Mihon, not a second reader pipeline. The canonical pins and update procedure are in `UPSTREAM.md` and
`scripts/webgpu-upstream/manifest.json`; feature disposition and verification live in
`FEATURE_LEDGER.md`.

## Canonical boundaries

- Mihon app baseline: `3866a85205811c76960fca5dfce31d67047d17f4` (webgpuviewer 60).
- Renderer baseline: upstream tag `60`, `10f716a2abc6f4d4e157a4a594bc6d71dd68556f`.
- `upstream/` contains the Mihon reader files. Keep their package names and structure recognizable;
  changes belong in small KMK islands which delegate outwards. Honour both `// KMK -->` and the KDoc
  ` * KMK -->` opening; either may close with `// KMK <--`. Renderer managed files follow the same
  fenced-overlay rule, and any boundary checker must accept both spellings.
- `Hyoukan*.kt` and the policy files outside `upstream/` own compatibility behavior. Do not copy a
  feature back into an upstream file to avoid writing a seam.
- `external/webgpuviewer-houri` is the renderer composite build. v60's `ImageFilterWgsl`, `Sampler`,
  Compose page host, HDR/gain-map path and native helpers are retained. The old `Rescaler`,
  `ReaderState`, `SettingsProfile` and `PageAnchor` library APIs are not restored. Superproject
  substitution targets upstream `:library` (publisher of `ca.mpreg:webgpuviewer`), not the retired
  fork-only `:webgpuviewer`; the managed catalog overlay aligns its AGP with the superproject.
- `scripts/webgpu-upstream/sync.py verify` checks reviewed base/overlay hashes, renderer ancestry,
  conflict markers and shared-i18n parity against the pinned Mihon `strings.xml` snapshot. With
  `--mihon-dir` it also rejects non-island additions in both Mihon and renderer files and re-reads
  that pinned file itself. Both line-comment and KDoc marker spellings must remain balanced.
  `refresh --write` blesses a reviewed overlay; `merge --write` three-way updates managed Mihon
  **and renderer** files, and with `--revision` re-records the i18n snapshot at that new pin;
  `i18n-snapshot --write` re-records it by hand (exit 2 if no Mihon checkout is reachable).
  The i18n layer fails on an upstream name this fork neither declares nor gives a recorded reason
  for, on a stale reason, on a duplicate declaration, and on a snapshot whose revision no longer
  matches the pin.

## Threads and ownership

| Thread/scope | Owns |
|---|---|
| Activity/MainScope | `ViewerChapters`, current page, navigation, preference collectors, restore and session close |
| `WebGpuViewer-Decode` (bounded pool, maximum two) | Original-byte read, validation, metadata, transforms, native decode, pixel preparation and adoption |
| `WebGpuViewer-Stream` (one) | `DownloadStream` waits and incremental decoder feeds |
| `WebGPU-Render-Thread` (one) | Device/surface, tile generation, filters, upload, render and present |
| `Dispatchers.Default.limitedParallelism(2)` | Animated frames after the first |

`lock` protects the upstream page cache, queue, chapter-preload set and deferred image cleanup. A
`ViewerReaderPage` is adopted only if it is still the identical object in the cache. GPU images own
native resources until `ImagePage.cleanup()`; translated and height-matched images have separate
owners in `HyoukanWebGpuRuntime`/spread state. `DownloadStream` has a second, network-buffer owner;
closing a reader drops that buffer, not the HTTP download.

## Decode and adoption contract

1. `startPageLoad` publishes FETCH/LOAD and watches loader status/progress. A chapter preload has one
   winner; a late pages emission retries
   once, rather than starting a poll per frame.
2. Whole-file decode reads original bytes once. `PageBytesValidator.inspect` rejects HTML, empty and
   implausible bodies before native code. `ImageDecoder` owns EXIF orientation and `PageName` tags;
   there is no app-level metadata parse.
3. `applyByteTransforms` runs enabled extensions in `order`, isolating failures and rethrowing
   cancellation. The original array is never mutated. `UpscaleReaderBridge` is the byte-upscale seam.
4. `ImageDecoder` decodes the display bytes at their source dimensions. Decode-while-downloading is
   retained for post-decode-only extensions; an active byte transformer bypasses streaming and uses
   the complete-file path. Streaming validation uses `DownloadStream.peek`, which never consumes
   input. Both whole-file and streaming header validation reserve the decoded aspect immediately.
   Partial previews and whole-file fallback remain upstream behavior. The loader never cuts a tall
   source image into reader pages; `Mipmap` owns GPU texture tiling.
   Whole-file eligibility is per page, not a static property of extension registration:
   `WebGpuExtension.requiresWholeFile(context)` defaults to `transformsBytes`, while the upscaler
   asks `isUpscaleActive` for the current manga. `startStreamDecode` is suspend and evaluates the
   active extensions in order, short-circuiting on the first whole-file requirement. Inactive
   upscaling therefore retains streaming; active upscaling uses complete source bytes.
   `WebGpuExtensionsTest` pins the default, context, ordering, short-circuit, and switched-off cases.
5. A page has exactly one decode owner. `HyoukanWebGpuStreamOwnership.kt` owns the decision, and it
   is a pure function so `StreamOwnershipHarness` and `WebGpuStreamOwnershipTest` can assert it:
   a streaming decode that is still making progress keeps the page; a stream that has made no
   progress for `STREAM_PROGRESS_DEADLINE_MS` (10s) hands it to the whole-file decode, which
   already holds the complete file. The handover finishes the stream's trace before cancelling its
   job, so the watchdog watches the decode that is actually running. The ownership check happens
   *before* `beginFeatureDecode`: a second trace for the same page used to replace the stream's
   trace in the observability map, which hid it from the watchdog and left `page.streaming` set, so
   no whole-file decode could ever run and the reader stayed on a strip of the page (issue #180).
   `beginFeatureDecode` now finishes the trace it supersedes, and `finishFeatureDecode` no longer
   unmaps a page that a newer trace has taken over. A stream that ends re-arms the page
   (`rearmAfterStream`) when nothing else owns it, and watchdog recovery cancels the stream job
   with the loader and watch jobs.
6. Still images arrive with EXIF already applied by decoder v18. Dual-page rotate-to-fit uses
   `ImageUtil.rotateQuarter`; `downsampleTargetForDisplay` uses `WebGpuMemoryBudget.maxDecodedPixels`.
   `ImageUtil.resize`/`resizeF16` is the only resize path.
7. PowerVR upload pacing is sampled before upload. Device generation is sampled before and after;
   `uploadIsOnCurrentDevice` rejects a rebuild-straddling result. A rejected result is cleaned and
   requeued, never adopted or shown as an error page.
8. The upstream cache adopts the page and `runPageDecodedExtensions` fires. Translation receives the
   original bytes, not the display-transformed bytes. Translation/compare and height-match output are
   selected at composition time and never replace the cache's original behind its back.

The custom loading screen remains on the v60 Compose host: `HyoukanLoadingScreen` rotates master's
`R.drawable.ic_houri` book/crystal vector with the splash's 1200 ms cubic easing, tints it with the
reader foreground, always shows the clamped percentage (including 0%), then shows `stageText`.
There is no old per-device pineapple texture cache to invalidate. `LoadingPolicyHarness` pins the
resource and behavior. Continuous placeholders use `PredictedImageSize` to reserve an aspect-correct
`ComposePageSize.Of`; header validation can replace the placeholder with a sized twin while keeping
progress/stage. Continuous loading chrome is capped to the first viewport in page units and
inverse-scaled against the host's width fit: centering it at five eighths of the *whole predicted
strip* puts it thousands of pixels off screen, and drawing it without the inverse scale magnifies it.
The width is the resolved content column, not always the full surface; live Compose placement and
GPU capture both use `continuousPageScaleAtZoom1(contentWidth, page.width)` and derive their left
edge from that same content width, so side-padded columns stay centered instead of snapping left.
Continuous `ProgressPage` sets `ImagePage.Compose.usesLiveWindow`: `ComposePageHost` places it directly
on every moving frame. It captures a snapshot fallback through warmup and until the first post-warmup
`dispatchDraw` really draws the child; only then does it drop scratch and skip further capture/upload.
A missed window pass therefore cannot leave the surface with no loading pixels. Ordinary Compose pages
retain stillness handover and snapshots. `docTopOf` walks backward as well as forward so live loaders above
the anchor keep their placement. `ComposeLiveContentHarness` and renderer `ComposeLiveContentTest`
pin the live/captured split; `LoadingPolicyHarness` and `ContinuousScaleHarness` cover geometry and
icon/easing/progress policy. Captures are paced after the first snapshot (`composeCaptureDue`, one
upload per 50 ms): a moving page is redrawn from the same snapshot at every position, so a faster rate
only refreshes the animated spinner inside it, and each extra upload is a full-viewport
`writeTexture` (measured dominating `WebGPU-Render-T` during loading on the emulator). Off-screen
pages capture nothing and keep their warmup for when they appear; on the emulator that alone cut
captures from 22 to 5 for the same seekbar-gesture sequence. An Auto continuous placeholder
starts at 0x0 and is excluded from the
first render walk: `ImagePage.Compose.resize` must invalidate when that first measurement arrives,
or live-window chrome has neither a snapshot nor a later frame that can discover it. Repeating an
unchanged measurement deliberately does not invalidate. `ComposeLiveContentHarness` executes this
exact 0x0 → measured → on-screen sequence. The placeholder's stage is observational only.
`DecodeTrace` retains its bounded outcome map, per-worker stage history and stall report.
`WebGpuDiagnostics.recordDecode` aggregates.

`holdUntilFinal` must not hold a repeated Loading stage: progress, stage text, animation and streaming
previews are live content, and suppressing their later frames leaves the first loading frame frozen or
blank. `HoldUntilFinalPolicy` permits every Loading and Final frame and holds only repeated Fast content;
`HoldUntilFinalHarness` and the renderer `HoldUntilFinalPolicyTest` pin that distinction.

A viewport resize preserves fractional continuous-page progress, but a placeholder gaining its real
decoded height preserves the absolute scroll offset (clamped only to a shorter page's bottom). Never
multiply by the decode growth ratio: near a placeholder's bottom that teleports past unread content.
`ContinuousAnchorHarness` covers both resize and decode correction. Compose loader→preview/final swaps
do not fade from the already-destroyed loader: that produces an opaque background veil, so
`shouldFadeDecodedReplacement` makes those replacements immediate while preserving other fades.

Whole-file reads stop at `memoryBudget.maxPageBytes()` during the read, and acceptable JXL input must
also fit `jxlPageBytes()` before enhancement. A missing stream first re-resolves through the loader;
a repeated miss or invalid bytes invokes `requerySuspectPage`, which permits one source requery per
stable chapter/index key. `HttpPageLoader.reloadPageFromSource` evicts the whole image and any legacy
split-segment cache keys, then resets Queue **without enqueueing**, leaving `startPageLoad` as the
single download/watch path. This is deliberately different from `refreshImageUrl`, which cannot
evict bad bytes.

## Priority and residency

`PriorityDecodeQueue` uses `decodePriorityFor`: current > on-screen > renderer demand > directional
preload, with distance capped and LIFO/FIFO tie rules intact. `HyoukanWebGpuScheduling` computes the
signed distance and last travel direction, and the distance continues across the seam into the
adjacent chapter (`crossChapterDecodeDistance`): a page in the chapter being scrolled into is the
nearest content ahead, so it must never fall to the OTHER band below pages far behind in the chapter
already read. `DecodePriorityHarness` and `WebGpuDecodePriorityTest` pin the cross-chapter scale and
ordering. `WebGpuViewer` uses the tested queue and a
pool sized by `decodeParallelismFor`, not an unbounded executor. Every renderer `fetchPage` is also
decode demand: a tall viewport or zoom can expose shells beyond the previous preload window, and those
must not remain IDLE. Identical queue re-offers are no-ops; genuine priority changes still reorder.

Continuous `fetchPage` uses `RelativePageWalk`: a bounded, anchor-identity-scoped sparse chain of
non-null `ViewerPage`s. Every cached hit must also pass the live `pageCache` identity check, and
`resolveAndUse` holds that same lock through preload and spread composition, so eviction cannot
split validation from use. Evicted/destroyed shells are pruned and rebuilt rather than rendered. The renderer's `maxScrollY`
(0..24) plus visible-page walk (0..24) used to restart at the anchor for every index, costing 600
linked-page steps per frame. The shared chain costs 24 on the first such frame and no further
navigation steps on an unchanged second frame; null neighbours stay retryable and paged spread
navigation remains canonical. Identity validation is scoped to the anchor, requested hit and
traversed pages rather than sweeping the whole cache for every request: one unchanged render-pair
dropped from 1,300 validations to 98, without weakening eviction recovery. `ContinuousPageFetchHarness`
and `RelativePageWalkTest` pin the counts, eviction recovery, large-jump retention and anchor
invalidation.

Derived spreads are non-owning views over the cached source pages; never clean their child images
from `ImageSpread.cleanup`. When a spread is replaced, invalidated, or cleared, use
`replaceSpreadPage`: it installs the new reference and sends the old spread through pin-safe cleanup,
so `TileRenderer` drops its old `PageTiles` instead of retaining abandoned tile resources. The source
pages still own and clean their images. `SpreadLifecycleHarness` and `WebGpuSpreadLifecycleTest` cover
replacement ordering, identity no-ops, and clearing.

**A filter that leaves the fullscreen chain still owns GPU objects.** `FullscreenFilterChain` retires
it and releases it on the render thread at the next `beginFrame` (or `cleanup`) - once per filter,
only if it has not been re-added, and only if its device generation still matches. `FilterLut3d` can
hold a multi-megabyte 3D texture and every `FilterFullscreen` holds up to four bind groups, and
nothing else will ever clean them: they are no longer in the chain, so the chain's own `cleanup`
cannot reach them. Do not clean on the assigning thread (a frame may still read it), and do not
drop it. `FullscreenFilterChainTest` pins the rule.

Translation invalidation is cache-scoped, never navigation: `invalidateTranslationSpreads` looks a
page's neighbours up in `pageCache` instead of reading `page.prev`/`page.next`. Those getters create
and evict pages and start chapter preloads, and this invalidation runs under the adoption lock and,
for compare mode, from the settings path. Compare invalidation is gated on the switch actually
changing; every other presentation preference would otherwise rescan every translation per tick.

Normal residency is Mihon's pinned-transition-aware cache. Other on-screen pages and LOADING/DECODING
pages are protected alongside current/keep/pinned pages, including when a neighbour-walk gap forces the
fallback victim. Memory eviction uses the same protected rules and an estimated RGBA+mip byte cost;
a Compose placeholder without a captured snapshot costs zero instead of creating phantom pressure.
`setChapters` preserves visible shells and in-flight work when a neighbouring chapter becomes ready.
Page lists are never rewritten by a mid-session split, so there is no list-version cache reset or
parallel page graph.

## Stuck-page ladder

The watchdog is observational between actions and never joins a native decode while holding `lock`.
It also timestamps load/watch attempts: a loader stranded before native decode recovers at
`STUCK_LOAD_DEADLINE_MS` (30s) rather than remaining LOADING forever. Attempts are per chapter/index
and rate-limited by `STUCK_REDRIVE_COOLDOWN_MS` (1.5s):

| Attempt | Action | Safety rule |
|---|---|---|
| 1–3 | `REQUEUE` | Requeue only when no native decode is active; never duplicate an active native page |
| 4–9 | `REBUILD` | Cancel loader/watch jobs, retire the shell and its image, create a fresh shell and queue it |
| 10 | `GIVE_UP` | Retire without requeue; a late native completion cannot adopt into the removed shell |

A rebuilt **current** page always installs a fresh cached shell and updates `currentPage`, including
GIVE_UP (`requeue=false`); otherwise rendering keeps pointing at destroyed content and fresh demand
has no shell to re-arm. Non-current pages allocate a replacement only when requeueing. Cache identity
checks and their keyed retry decisions run under `lock`, never as an unlocked check-then-act race.

`WebGpuDiagnostics.recordLadder` and the stall counter expose each rung. Continuous render demand
cannot immediately undo GIVE_UP; only genuine absence past the fresh window, a successful decode, or
an explicit user retry re-arms the budget. No timeout is represented as a successful decode.

## Device and surface recovery

The renderer companion owns instance/adapter/device and one generation counter, shared with
`FormatKeyed`/`deviceCache`. `WebGpuRenderer.kt` is the v60-shaped frame/surface implementation;
`WebGpuDeviceRuntime.kt` owns native/device setup, `WebGpuRecovery.kt` the bounded recovery ladder,
`WebGpuFrameDiagnostics.kt` failure/probe accounting, and `WebGpuDeviceCaches.kt` the small reset set.
A device-loss callback or observed native loss marks the old device unavailable, records
`DeviceLossSignal` and notifies listeners. Adapter instances are never reused; recovery requests a
new adapter/device and pumps process events before deferred teardown. `reinit` is the pre-viewer
probe; the swapchain ladder is surface → device → fresh instance → park, with bounded backoff.
A lost device's `GPUSurface` is abandoned without calling `close()`: native Dawn can crash inside
that call after loss. `closeSurfaceForRecovery` retains the healthy close path and the lost-device
gate; `SurfaceRecoveryHarness` and renderer `SurfaceRecoveryPolicyTest` cover both branches.

Generation-aware pipelines need **no** `resetForDeviceRebuild` methods. The actual reset set is
transition snapshot textures/deferred views and the font family cache; transition/text samplers use
`deviceCache`, and a directly retained `Font` re-uploads its CPU atlas mirror on the new generation.
`Hdr.resetSurfaceSupportForBackendChange` clears the surface-format/HDR answer so a new backend is
actually measured. Prewarm is diagnostic only, not a substitute for invalidation.

**A `by lazy` GPU handle is a device-generation bug.** Every process- or viewer-lifetime object that
caches a `GPUBuffer`, `GPUSampler`, `GPUTexture` or view must follow `WebGpuRenderer.deviceGeneration`
through `deviceCache`/`GenerationCache`, or drop the handle when the generation moved (never destroy
it - the retired device owns it). This covers app-layer fullscreen filters too, not just the renderer:
the dark-mode uniform buffer and the LUT's texture/sampler were `by lazy`, so the first frame after a
recovery bound handles from the retired device - the exact "associated with [Device], cannot be used
with [Device]" rejection that loses a PowerVR device again and loops with no image. `Mipmap`'s shared
1x1 placeholder and `TileRenderer`'s companion samplers, bind-group layouts and pipeline layouts had
the same shape and are generation-checked now.

`ImageViewerState` initializes `dirty` and `renderWake` before constructing its tile renderer: assigning
`enabled = false` synchronously calls `invalidate()`, and doing that before those fields exist crashes
cache-disabled/PowerVR viewer construction. `ImageViewerStateConstructionHarness` executes this real
path with only platform/GPU boundaries replaced.

Page-turn springs use `PageTurnMotion.OFFSET_VISIBILITY_THRESHOLD` (0.0001 viewport), not the 0.002
used by pan/zoom motion. Offset is measured in whole viewports: the old threshold let the final frame
sit several physical pixels from rest before the page-change snap, which presented as a directional
jump in Basic, flip and cube transitions. Both gesture release and `animatePageTurn` use the constant;
`PageTurnMotionTest` keeps the residual below half a pixel even at 4096 px. The renderer's mixed JUnit
4/Jupiter suite runs as `:webgpuviewer:library:testDebugUnitTest` (63 tests), with default Android
stub return values enabled because pure page-policy tests initialize `WebGpuRenderer` and `Log`.

`ImageViewerState` registers rebuild/loss listeners. Its tile renderer is **abandoned**, not cleaned
through dead handles: worker jobs are cancelled, references dropped, and a fresh `TileRenderer` gets
the previous filters, samplers, LUT and cache policy. `RenderProbe` tracks encoded page/image quads;
`GpuTrace` is a bounded chronological ring. Both viewer finally blocks call `onSurfaceDestroyed`
before HDR/native cleanup. `ImageViewerState.cleanup` shares the same detach-first path, once per
lifecycle and reset by `init`; an idle render mutex adds no drain wait. No health record gates
provider selection; availability plus the high-quality
switch are the only offer gates.

## Memory and quality

`WebGpuMemoryMath` is Android-free and harnessed; `WebGpuMemoryBudget` only samples Android state and
publishes immutable snapshots. `DeviceTier`/`MemoryPressure` are shared with `core:common`.

- `decodedPagesBytes` drives protected-page eviction. Current, on-screen, pinned and in-flight pages
  are not dropped merely because a timer fired.
- `maxDecodedPixels` controls decode-time downsampling with a display-width floor. The mip chain is
  included in memory estimates.
- `tileCacheBytes` goes through `ImageViewerState.setCacheByteBudget`; `onLowMemory` sheds tile atlas
  and fullscreen filter pool. `memoryBudgetAction` owns the complete decision: a first/worse sample
  or explicit platform trim sheds, while a steady TIGHT/CRITICAL poll does not. Recovery compares
  against the level last acted on, so a later stable ROOMY sample can complete it; an explicit
  ROOMY trim also recovers after that stable window. Low-RAM/TINY tiers REARM without restoring a
  budget they must keep shrunk and record ROOMY as the marker, preventing an immediate second
  ROOMY shed. `resolveTileCacheBudget` prevents
  the next nominal publication from regrowing the live budget before `restoreMemoryBudget`.
  `criticalBackoffMs` starts at 2s, then grows to the 16s ceiling (the old reversed clamps made the
  ceiling unreachable). `MemoryBudgetHarness` covers 120 steady polls, stable recovery, low-RAM
  re-arm, explicit trim and the backoff curve; `TileCachePolicyHarness` covers budget restoration.
- `fastRenderingOnly`/the existing fast-render preference disables tile generation. `holdUntilFinal`
  remains v60's separate fast/final presentation policy.
- `TileCachePolicy` follows the preference on PowerVR exactly as upstream does. With the cache off,
  `ImageMipPolicy` builds a complete chain and selects the nearest level for the draw scale, avoiding
  full-resolution screentone aliasing. Upload pacing is a separate policy and applies only to PowerVR.
- The continuous shared pass and its page/fade draws share `ContinuousPagePipeline`: tiles on means
  stencil attachment plus masked pipelines; tiles off means neither. Do not change only one side.
- Chunked page entry (`TILES`/`JIGSAW`/`ASSEMBLER`/`MASONRY`) is one draw path. The renderer's
  `PageEntryChunks.kt` owns the pure layout - pieces are disjoint rects that exactly tile the page
  - and `drawChunkedEntry` draws each piece by its own source rect, so pieces never double-blend
  and the pixel work stays near one page draw. The page-level `pageEntryFrame` stays identity for
  these styles; their motion comes from `chunkEntryFrame`. When scrolling back up only the
  vertical direction mirrors (`ImagePage.entryReversed`, fixed when the entry starts): rows
  stagger bottom-to-top and bottom origins slide down, while horizontal origins keep their
  direction. `PageEntryChunksHarness` and `PageEntryChunksTest` pin the tiling, determinism,
  stagger, endpoints and the vertical-only mirror. Static tiles stay suppressed for every
  entering style. `pageEntryDrawsChunks` must return false at progress 1: a settled page uses
  the ordinary whole-page fast/tile path, not the per-piece path for the rest of its life.
  Loading percentage updates use `forLoadingProgress` (10 Hz with the final value retained), so
  source progress cannot drive one recomposition per tick.
- **A chunk's source rect is in page pixels, not page fractions.** `PageEntryChunks.kt` cuts the
  page in fractions, but `drawChunkedEntry` multiplies them by the page's pixel size to get the
  source rect, so the rect that reaches the renderer is in page pixels. The page's pixels map
  across the settled screen rect through `PageEntryPlacement` and `pageEntryPieceX`/`pageEntryPieceY`
  (pure, same file): the visible part of the page (the crop, or the whole page) fills the settled
  rect, and a piece scales around its own centre and slides by a fraction of the placement's
  `offsetHeight` - the page by default, the viewport from the continuous state, so a long page
  does not move proportionally farther (and read as faster) in the same duration. Mapping
  page pixels as if they were fractions puts every piece thousands of pixels off its slot, so
  the chunked styles draw nothing and the page just appears - reported as "tile-based animations
  do not render". `PageEntryChunksHarness` and renderer `PageEntryChunksTest` pin the mapping:
  every piece lands inside the settled rect, the crop fills it, and the centre does not move
  while a piece scales. The layout is cut once per page and cached (`entryChunksFor`, a bounded
  LRU keyed by style, direction and page size) instead of being re-derived with its PRNG on
  every frame of the entry, and a piece whose transformed bounds miss the target is skipped
  before its draw, so a page much taller than the viewport does not pay for the pieces no one
  can see.
- **An entry animation's clock starts when the page is in the viewport, not when it enters the
  render snapshot.** The continuous walk includes decoded pages up to a tile beyond either
  viewport edge so their tiles can be prepared; starting the 180 ms clock there spends the whole
  motion off screen and the page is already settled when it scrolls in - reported as "the
  animations don't work, pages zap in". `pageEntryInViewport` (pure, in `PageEntryMotion.kt`) is
  the gate; a started clock still runs to completion so leaving early cannot freeze a page
  mid-entry. `PageEntryChunksHarness` and `PageEntryMotionTest` pin the geometry.
- **Entries are queued and staggered, and their length is a setting.** Pages that scroll in
  together wait in `PageEntryQueue` (`PageEntryMotion.kt`, bounded at four), ranked by
  `rankEntryCandidates`: the read-through page first, then the most visible
  (`pageVisibleFraction`), then reading order of travel. Ranking by visibility is what keeps a
  bounded queue animating the page the reader is looking at instead of whichever page the walk
  reached first. A waiting page stays hidden until its turn, and a page that leaves the walk or
  finds no room settles instead of waiting forever. Only a page still in the viewport may wait:
  a queued page that scrolls out is dropped - nothing was drawn, so it can animate when it
  returns - instead of spending its animation on preload and delaying the visible pages. The
  next queued page starts `pageEntryStaggerNanos` (half the entry duration) into the previous
  one, not after it finishes: by then the previous page has spent ~87% of its motion, so the
  seam stays readable while a burst of pages runs as an overlapping wave instead of filling the
  screen one page per full duration. `pageEntryMayStart` also caps concurrent entries at
  `PAGE_ENTRY_MAX_CONCURRENT` (two), which bounds the per-frame entry draw work however many
  pages are in flight. The duration is pinned on the page at `beginEntry`, so changing the
  setting live never rewinds a running entry (progress is elapsed over duration). A page that
  finds no room is marked `entrySettled` and drawn in place - it must never start its clock
  later and jump back to invisible. A queued page is not drawn at all - a full-page draw at
  alpha 0, or every chunk of a chunked style, is pure GPU waste. `pref_page_entry_duration`
  (percent, default 100, clamped 25-400) scales every style's own duration through
  `pageEntryDurationMs(animation, scale)`; 100% is exactly the old timing.
  `PageEntryQueueHarness`, `PageEntryQueueTest`,
  `PageEntryChunksTest.durationScalesWithTheSetting`,
  `PageEntryMotionTest.theNextEntryStartsStaggeredIntoThePreviousOne`,
  `PageEntryMotionTest.startsAreCappedAndSpaced`,
  `PageEntryMotionTest.admissionRanksReadThroughThenVisibilityThenOrder` and
  `PageEntryMotionTest.visibleFractionMeasuresTheOverlap` pin it.
- **An entry animation owns its page's appearance.** `ImagePage.beginEntry` cancels a running
  replacement fade, and `fadeIn` refuses to start while an entry is active: both write the same
  alpha veil from different clocks, so together they flickered the page and the 200 ms fade
  overrode the entry's alpha whatever its duration. `isSettled` also requires the entry to be
  over, so `holdUntilFinal` cannot hold a chunked entry's frames after its first one.
- Continuous fast and tile-cached pages share `ContinuousPageGeometry` for their vertical bands. Both
  snap the same camera anchor and consume the original `docTop`/`contentHeight`: the old raw-camera
  fast draw disagreed with the snapped tile clip by up to half a pixel on mixed-coverage frames, and
  reconstructing the tile top from a float center/half-height lost low bits on long documents. This
  caused the occasional thin black line between pages; do not hide it with an arbitrary overlap.
  `ContinuousPageSeamHarness` and renderer `ContinuousPageSeamTest` cover both mixed-path orders,
  fractional zoom/translation, crop shifts, intentional gaps and long-document offsets.

## Position restore

`WebGpuReadingPositionStore` owns the `webgpu_positions` SharedPreferences file and the v3 seven-field
record: `v3|pageIndex|documentY|offsetX|zoom|fraction|timestamp`. v2 six/seven-field and tagless
legacy records remain readable, with a 30-day TTL, bounded entries and finite-value sanitizers. The
app-owned `PageAnchor` replaces the removed renderer class; do not reintroduce that library API.

Restore is generation-scoped. A continuous target is ready once its placeholder has measured geometry;
it need not finish decoding, while paged zoom still waits for real decoded bounds or an error page. The
stored fine-grained page index selects the shell as well as its scroll offset, with `requestedPage` as
the fallback for missing/stale anchors. A user scroll, chapter change, explicit seek or teardown wins.
Continuous restore uses v60's `ContinuousPosition`; paged restore clamps zoom and horizontal pan to the
live page. Saves resolve the actual read-through page (including chapter edges), are coalesced by
`ReadingPositionSaveGate`, and are skipped while a restore is pending **or incognito is active**. The
incognito guard lives in `saveFeaturePosition`, because this separate SharedPreferences store would
otherwise bypass `ReaderViewModel`'s database guard and resume a later ordinary session at the
private session's position. Leaving the old record untouched deliberately restores the pre-incognito
anchor. Explicit jumps, Activity stop and destroy force the final write through the throttle.
`WebGpuRestoreHarness`, `WebGpuRestorePolicyTest`, `WebGpuIncognitoPolicyTest` and
`ReadingPositionSaveGateTest` cover these rules. A chapter already marked read never restores its
fine-grained anchor - it restarts at its first page, and the stored entry is cleared
(`shouldRestoreFeaturePosition`).

Continuous progress has two clocks: the current anchor owns chapter transitions, while read-through
owns ordinary intra-chapter progress. `WebGpuContinuousProgress` reports the anchor immediately when
its stable chapter identity changes, even if read-through is unchanged, and accepts subsequent
read-through only from that same chapter. Explicit moves reset the reporter. Do not report every
`onViewport` read-through directly: a tall first page otherwise leaves the bars on the old chapter
and a stale viewport can undo a jump. `ContinuousChapterProgressHarness` and
`WebGpuContinuousProgressTest` cover forward/backward totals, stale transitions and jumps.

## Device creation and recovery

Initial and recovered devices both use canonical v60 creation: a Compatibility adapter/device,
optional `TimestampQuery`, adapter texture/immediate limits, and no `CoreFeaturesAndLimits` upgrade.
Non-PowerVR adapters therefore lose the old fork's optional core upgrade; PowerVR behavior is
unchanged because it already stayed in Compatibility mode. This does not remove Hyoukan recovery,
device generations/caches, PowerVR probe policy, upload pacing, or diagnostics.

## Decoder orientation ownership

`ca.mpreg:imagedecoder` v18 applies EXIF orientation itself. Its native decode options set
`apply_orientation = true`, swap reported width/height for axis-swapping orientations, and orient the
output buffer before the app sees it; the Kotlin API has no opt-out. Do not parse EXIF in the app or
rotate decoded pixels a second time. Whole-file and streaming decodes must both rely on the decoder.
The old `FeatureImageMetadata`/`WebGpuExif` path was removed in Wave A because it double-rotated only
the whole-file path. Dual-page rotate-to-fit is separate and uses upstream `ImageUtil.rotateQuarter`
with 4 bytes/pixel for SDR and 8 for HDR output. Accepted upstream residual gap: decoder v18 leaves HEIF/AVIF
orientation at 1, so those formats do not gain orientation support from this correction.

## Filters, ArtCNN and HUD

`HyoukanWebGpuPresentation` maps the existing keys to v60 fullscreen filters: brightness/contrast,
sharpen, HLG, LUT, e-ink grayscale and hue-preserving dark mode. E-ink also raises the contrast floor
and selects no transition. Custom LUT parsing remains off the render thread and generation-gated.

`ArtCnnImageFilter` is a real v60 `ImageFilter`: the C4F16 compute passes/weights are preserved,
`scale=2`, `halo=8`, RGBA16Float output and generation-aware pipelines. It is composed with upstream
WGSL image filters rather than replacing them. A failure backs off and lets the chain fall back.

Upstream user WGSL/sampler controls remain available through `WebGpuViewerSettings`, bound directly
to `ReaderSettingsViewModel.preferences`. `HyoukanPerfHud` is a debug-only Compose overlay showing frame time,
FPS, generation, presented/parked frames, pressure and `RenderProbe`; it is not a release-only no-op.

## Settings ownership

`ReadingModePage` owns every preference Hyoukan already had: reading mode, orientation, navigation,
scale/crop, continuous layout, dual-page layout and transitions. The upstream `WebGpuViewerSettings`
panel adds only v60 controls with no existing equivalent: crop-instead-of-zoom, the double-tap gesture
disable, fast/final rendering and WGSL/sampler configuration. Do not append Mihon's whole settings
panel after Hyoukan's, and do not restore property facades such as `val cropBorders get() = cropBorders()`
to make that whole panel compile, including the `ReaderSettingsViewModel` snapshot proxies that only
fed those duplicate rows. Dual-page mode has one storage path: `WebGpuSettingsBridge` derives
`DualPageView` from `dualPageSplitPaged()` and `pageLayout()`; the ported `pref_dual_page_view` store was
dead and is deliberately gone. `WebGpuSettingsPanelTest` pins these boundaries and the retained controls.

Paged tap zones resolve through shared `ViewerNavigation.actionOf` exactly once, then call
`moveForward`/`moveBackward`. Raw `LEFT`/`RIGHT` must not also apply `isReversed` in `onTap`:
`moveLeft`/`moveRight` already own the physical spread reversal, so a second inversion made RTL taps
and both chapter-edge directions move opposite the tapped side. `WebGpuTapNavigationHarness` covers
raw and named zones, every inversion mode, direct/transition chapter boundaries and menu taps.

## Diagnostics and health

`beginFeatureDiagnostics` starts a bounded session and marks an unclean session in flight. Drawn-page,
presented-frame, park, device-loss, recovery, eviction, budget and decode facts are recorded. Close
compares presented/parked deltas, captures live renderer/`RenderProbe` state and applies
`sessionVerdict`: healthy, dead-at-exit, parked, loss-thrash or never-drew. Notable sessions are
exported through `xLogE`; the unclean marker is consumed at the next provider offer.

`WebGpuHealthPolicy` is build-scoped diagnostic bookkeeping only. It must not demote the next reader
to a legacy viewer. `WebGpuOffer` checks the global switch → the paged-only/mode choice → actual
availability, with `reinit` for a lost but previously initialized device. `webGpuPagedOnly` defaults
off; when on, it declines only Webtoon/continuous-vertical before the availability probe, and the
`ReaderActivity` collector rebuilds the viewer when either renderer preference changes. MTL is also
paged-only: `scheduleTranslation` returns immediately for a continuous viewer, and legacy Webtoon
holders skip MTL while retaining the separate upscaling path.

## Offline verification

No Gradle build is required for policy work. Use:

```bash
scripts/kotlinc-check/check.sh <changed Kotlin files>
scripts/kotlinc-check/check_app_overlay.py         # strict project imports + dependency closure
scripts/kotlinc-check/check-renderer.sh            # real renderer library + cached AndroidX WebGPU API
scripts/kotlinc-check/check-renderer.sh --run-harness scripts/kotlinc-check/renderer-harness/ImageViewerStateConstructionHarness.kt
scripts/kotlinc-check/check-renderer.sh --run-harness scripts/kotlinc-check/renderer-harness/ImageMipSelectionHarness.kt
scripts/kotlinc-check/check-renderer.sh --run-harness scripts/kotlinc-check/renderer-harness/ComposeLiveContentHarness.kt
scripts/kotlinc-check/run-harness.sh               # app-overlay preflight + all behavior harnesses
python3 scripts/webgpu-upstream/sync.py verify --mihon-dir /path/to/mihon
python3 scripts/webgpu-upstream/test_sync.py
python3 -m py_compile scripts/webgpu-upstream/sync.py
```

Relevant harnesses include `DecodePriority`, `DecodeQueue`, `DecodeBytePolicy`, `SourceRequery`,
`LoadingPolicy`, `HoldUntilFinal`, `ContinuousChapterProgress`, `ContinuousPageFetch`, `ContinuousPageWalk`, `ContinuousPageSeam`, `ContinuousAnchor`, `ContinuousScale`, `ContinuousRenderPass`, `WebGpuTapNavigation`, `WebGpuRestore`, `RenderDemand`, `Residency`, `PageLiveness`, `PageSwap`, `StuckLadder`, `SpreadMath`, `MemoryBudget`, `DeviceMemory`, `ImageValidation`, `ImageMipPolicy`,
`ColumnWidth`, `SessionHealth`, `WebGpuHealth`, `WebGpuOffer`, `StreamOwnership`,
`UploadGeneration`, `UploadPace`, `DeviceLossSignal`, `GenerationCache`,
`RenderProbePolicy`, `SwapchainRecovery`, `TileCachePolicy`, `ArtCnnPolicy` and
`Diagnostics`. Master reconciliation also adds `LibraryUpdate`, `CustomShortcutIconSource` and
`NovelSwipe`. The pure JUnit suites additionally cover zoom geometry, page keys/page-list watch,
extension ordering, filters, LUTs and position parsing. `check_app_overlay.py` is the separate strict import
preflight: it indexes project declarations, rejects missing project-local imports, and follows their
transitive source closure from the whole WebGPU package and its reader/loader/settings integration
seeds. Its self-test rejects the audited `ReaderError`, `launchOrToast`, `mihon.icons.*` and stale
member-import failure classes. It does not type-check Android/Compose, external artifacts or member
signatures, and narrowly allowlists generated resources/SQLDelight/Metro names; it is not a Gradle
substitute. Its `code_only` lexer cannot follow nested quoted strings inside a Kotlin string
template: hoist substitutions such as `path.replace("'", "''")` into a local `val`, or declarations
after that point disappear from the index and produce a false unresolved-import report. A timed-out
harness command is not a failed assertion: rerun it with a larger timeout and report the actual
result separately.

## App unit tests

The app module's unit tests are flavored: `compileMtlDebugUnitTestKotlin` and
`compileNomtlDebugUnitTestKotlin`. The unqualified `compileDebugUnitTestKotlin` resolves in the
flavorless modules (domain, data) and never compiles the app's test sources, so a broken app test
can survive a whole sweep. The bugsanitizer default sweep therefore runs `app:testMtlDebugUnitTest`
and compiles `app:compileNomtlDebugUnitTestKotlin`.

The vendored upstream viewer lives in `viewer/webgpu/upstream/`, but that directory is **not** a
package: the files keep Mihon's `eu.kanade.tachiyomi.ui.reader.viewer.webgpu` package, so upstream's
nested classes are imported as `...webgpu.WebGpuViewer.PageKey` and `...WebGpuViewer.SpreadPosition`.
They cannot be reached through the app's `PageKey` typealias either - Kotlin does not resolve a
nested class through a type alias - so `PageKey.Reader` does not compile.

## Symptom → first check

| Symptom | First check |
|---|---|
| HTML/empty page error | `PageBytesValidator` verdict and the page's source response; do not debug native decoder first |
| Same corrupt page returns after retry | `requerySuspectPage` budget and segment+parent eviction; `retryPage` alone can reuse bad cache bytes |
| Loading page/icon regression | `LoadingPolicyHarness`, `ComposeLiveContentHarness`: continuous loaders use the live window, never bitmap capture |
| Black loading screen until the decoded page pops in | `ComposeLiveContentHarness`: an Auto 0x0 loader must invalidate on its first measurement, and live chrome must retain a snapshot fallback until a post-warmup window draw proves presentation |
| Loading UI frozen on its first frame with Hold until final | `HoldUntilFinalHarness`: Loading is live; only repeated Fast content may be held |
| Cache-disabled/PowerVR viewer construction crash | `ImageViewerStateConstructionHarness`; `dirty`/`renderWake` must precede the tile renderer's synchronous invalidation |
| A fling jumps pages/chapters while placeholders load | `ContinuousPageWalkHarness`; zero/invalid content height must stop the forward walk at that page's top with no carried delta |
| Decode-size correction jumps toward the page/chapter end | `ContinuousAnchorHarness`; decode growth preserves absolute offset, viewport resize preserves fraction |
| A tall/zoomed-out viewport leaves later placeholders unloaded | `RenderDemandHarness`; renderer fetch must queue shells beyond the old preload window |
| Repeated same-page placeholders | `DecodeTrace` stage, `recordEviction` churn, `ResidencyHarness`, cache resets and queue priority |
| Tiles blur/reload every polling interval | `MemoryBudgetHarness`: steady pressure must not repeat `onLowMemory`; check `actedAtPressure` and recovery re-arming |
| Stutter for a few seconds when scrolling into a new chapter | The adjacent chapter's preload window must be measured, not OTHER: `crossChapterDecodeDistance` continues the signed distance across the seam, and `DecodePriorityHarness` asserts that the entering chapter outranks a far-behind page. A chapter-local distance puts the whole new chapter below everything already read. |
| Continuous scrolling latency on every device | `ContinuousPageFetchHarness`: the two ordinary render walks cost 24 first-frame navigation steps, not 600, and zero additional steps when unchanged; cache validation must stay scoped (98, not 1,300, on that unchanged pair), and evicted shells must fail the identity check |
| Continuous frames rejected for a Stencil8 attachment mismatch | `ContinuousRenderPassHarness`; cache-off passes and every page/fade pipeline must agree |
| Thin flickering black line between continuous pages | `ContinuousPageSeamHarness`; fast and cached pages must share the snapped camera and original-input page band, including long-document offsets. During entry animation, `continuousPageDrawPlan` must suppress static tiles entirely and the fade veil must use the same transformed band; drawing both paths causes a stationary/animated double image and doubles GPU work |
| Continuous entry animations do not play (pages snap in) | The entry clock must start only when `pageEntryInViewport` says the page is in the viewport - the render walk includes decoded pages a tile beyond either edge, so a clock started on the snapshot finishes off screen. Also check `entryAnimation` is not NONE and `Hdr.requestFrame` is armed |
| Tile/jigsaw/assembler/masonry entry styles render nothing (the page just appears) | `PageEntryChunksHarness`: a chunk's source rect is in page pixels, so it must map through `PageEntryPlacement`/`pageEntryPieceX`/`pageEntryPieceY` into the settled rect. Mapping page pixels as fractions puts every piece thousands of pixels off its slot |
| PowerVR screentone moiré | `ImageMipPolicyHarness` and the real `ImageMipSelectionHarness`; nearest mip selection and the tile-cache preference, not decoder downsampling |
| Loader never reaches native decode | `PageLivenessHarness`; load/watch timestamps and the 30-second recovery deadline |
| The reader freezes on a strip of the page and only recovers after the chapter is reopened | `StreamOwnershipHarness`: the streaming decode owned the page and never ended, and the whole-file decode refused to start while it did. The stream must hand the page over after `STREAM_PROGRESS_DEADLINE_MS` of no progress, and a superseded trace must be finished, not replaced |
| The render surface stops updating while the page counter and the rest of the UI keep working | A `GPUBuffer` map awaited on the render thread: its callback runs only while events are processed, and a map awaited under the render mutex without a pump parks that mutex forever. Every such await must pump - `ErrorScopes.pumpingEvents` (see `WebGpuFrameDiagnostics.resolveTextureSample`); `mapAndAwait` alone does not |
| A decoded page flashes through a background frame | `PageSwapHarness`; Compose loader replacements must not start a background veil |
| Decode stops after a rebuild | Upload generation triple and whether the old shell was retired; never reuse a retired adapter. Recheck the generation under the adoption lock too: acceptance before that lock still left a rebuild window that could strand a retired texture on the page |
| Black screen with `frames=0` | Surface acquisition/detach, swapchain ladder, `GpuTrace`, not image quality settings |
| Black screen with `frames>0` and `quads=0` | Page geometry, spread composition, tile coverage and `RenderProbe.lastPage/lastRect` |
| Black screen with quads present | `RenderProbe.textureSample`, HDR format and compositor/filter chain |
| Memory/device loss on large pages | `maxDecodedPixels`, mip-inclusive page bytes, decode pool size and live pressure, not just total RAM |
| Restore lands mid-document or at zero | `WebGpuRestoreHarness`: fine page selects the shell, measured continuous placeholders are ready, final saves bypass throttling |
| Continuous progress stays on the old chapter or jumps back | `ContinuousChapterProgressHarness`: the anchor owns chapter changes; only same-chapter read-through owns ordinary progress |
| Disable zoom out is ignored in continuous mode | `WebGpuRestoreHarness` zoom policy checks: enabling `webtoonDisableZoomOut` sets the fitted-width floor and pulls an already-zoomed-out strip home; disabling it allows the 0.1 floor |
| WebGPU paged RTL taps or chapter edges move opposite the tapped side | `WebGpuTapNavigationHarness`; route zones through shared `actionOf` to `moveForward`/`moveBackward`, with no second raw-zone `isReversed` reversal in `onTap` |
| Basic/flip/cube page turns jump a few pixels as they settle | `PageTurnMotionTest`; both page-turn springs must use the sub-pixel `PageTurnMotion` threshold, not the pan/zoom threshold |
| Translation appears then disappears | Compare selection, translated-image ownership, spread invalidation and eviction cleanup |
| ArtCNN does nothing | Whether tiles are enabled, whether the filter is in `imageFilters`, and its backoff/log line |
| `nativeProcess$upscale` / `nativeDestroy$upscale` is missing on ARM | `upscale/AGENTS.md`: pin the internal JNI methods with `@JvmName`; a loaded library/session is not proof of inference |
| Per-manga upscale opt-out is ignored with default-on | `UpscaleMangaStore.storedOverride` must distinguish unset from explicit false; global/per-manga/category/default order belongs to `UpscaleEnablement` |
| Online pages never stream even with upscaling off | `requiresWholeFile` must be evaluated per page, not from static extension registration |
| The same page pays native upscaling repeatedly | Inspect cache hits and `UpscalePageCache`: PNG output must pass cache-header validation instead of being deleted on every read |
| A Vulkan screenshot is black even though decode succeeded | Not output evidence by itself. Inspect the cached image bytes and DecodeTrace/draw diagnostics; direct GPU presentation is not always captured |
| `WebGPU error ... usage ... doesn't include TextureUsage::CopySrc` and a dropped frame | `Mipmap` tile textures must be created with `CopySrc`: the one-shot `RenderProbe` readback copies from them, and a missing usage bit invalidates the whole command buffer at submit |
| Restored paged enhancement stays stuck while other pages fill the upscale cache | Check `executePrefetch` enablement and `processStep` single-flight. Opted-out prefetch used to build the backlog; display/prefetch used to repeat the same cache key. Do not change decode geometry for this |

## Update discipline

When upstream changes, update both pins deliberately. Run the sync tool in dry-run first, resolve
conflicts in `// KMK` seams, then review `FEATURE_LEDGER.md` for newly native equivalents and changed
lifecycle assumptions. Do not replay the old fork's 333 renderer commits or restore removed
subsystems just because they existed. Add user-visible changes to `RELEASE_NOTES.md` and update this
guide whenever a new observation changes a rule above.
