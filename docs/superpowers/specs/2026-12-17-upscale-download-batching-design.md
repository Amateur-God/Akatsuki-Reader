# Download-time upscale batching

Date: 2026-12-17
Status: approved design, not implemented
Area: `:upscale` spine + `DownloadUpscaleWork` (app)

## Context

`DownloadUpscaleWork` rewrites a downloaded chapter page by page. For every image entry it
calls `UpscaleController.upscaleDisplayBytes(..., ReaderKind.DOWNLOAD)`, which plans, runs one
native inference and writes the result back beside the original; the chapter is swapped in only
when complete. Sources that ship very short pages (a webtoon cut into ~450 px chunks) therefore
pay one full inference setup per tiny page, and the model sees each page's edges clamped against
nothing instead of against its neighbours.

This design batches consecutive pages of one width into a single stitched image, runs one
inference on it, splits the result back into pages, and writes each page under its original
entry name. Batching applies to download-time upscaling only. The reader, prefetch and page
cache keep their current one-page contract.

## Goals

- One native inference per batch of consecutive same-width pages during download upscaling.
- Page identity preserved: same entry names, same order, one output image per input image.
- No change to reader behaviour, cache identity, prefetch or single-flight.
- Bounded memory: a batch never exceeds what one maximum-size page already costs today.
- A pure, harnessable planner for the "intelligent end tracking" (balanced batches, no stub tail).

## Non-goals

- Fixing the reported inference freeze. That is a separate native-hang investigation.
- Batching in the reader, on-demand or prefetch (deliberately rejected: a batch delays the
  first page).
- Changing model caps, native code, or the tile loop.
- Parallel inference. `InferenceGate` still serializes native work.

## Hard constraints (verified in code)

The batch limits are much tighter than the policy's 16 MP input cap, because the JNI checks the
*native* output size:

- `upscale_jni.cpp` rejects `nativeWidth * nativeHeight > 16 MP`, or either native side > 8192
  (`kMaxPixels`, `kMaxDimension`, checks before the tile loop).
- Native dimensions are source x `nativeScale`. A batch's stitched source is therefore bounded
  by `16 MP / nativeScale^2` pixels and `8192 / nativeScale` per side.
- At 2x: <= 4 MP and <= 4096 px tall. For 1200-wide, 450 px pages that is 7 pages per batch.
- At 4x: <= 1 MP and <= 2048 px tall. For the same pages that is 1 page, so batching is nearly
  a no-op at 4x for normal widths.
- `UpscalePolicy.MAX_INPUT_BYTES` (30 MB) bounds the summed encoded source bytes of a batch.
- The plan's scale, model family and backend are config-level, so every page of a chapter
  resolves the same native scale; one representative page is enough to derive the caps.

Expected gain: about 10% fewer tiles for 450 px pages at 2x (40 tile rows separately vs 36 for
ten pages), fewer per-page decode/resample/encode setups, and real neighbour context at page
seams. This is a solid improvement, not an order-of-magnitude one.

## Components

### `upscale/batch/BatchPlanner.kt` (pure, no Android imports)

```kotlin
data class PageGeometry(val index: Int, val width: Int, val height: Int, val byteCount: Long)

data class BatchCaps(
    val maxWidth: Int,      // 8192 / nativeScale
    val maxHeight: Int,     // 8192 / nativeScale
    val maxPixels: Long,    // 16 MP / nativeScale^2
    val maxBytes: Long,     // 30 MB summed source bytes
)

data class PageBatch(val pages: List<PageGeometry>) {
    val width: Int
    val totalHeight: Int
    val totalPixels: Long
    val totalBytes: Long
}

object BatchPlanner {
    fun plan(pages: List<PageGeometry>, caps: BatchCaps): List<PageBatch>
}
```

Rules:

1. Only consecutive pages of equal width are grouped. A width change ends the run.
2. Greedily add the next page while the batch stays within every cap. `width * nativeScale`
   must also fit `maxWidth`, otherwise the page is a singleton.
3. A page that cannot fit even alone becomes a singleton batch (it runs through the existing
   single-page path, so behaviour is exactly today's).
4. Tail rebalance: when the greedy result ends with a final batch whose pixel fill is below half
   of the previous batch's, re-split the last two batches evenly by pixel weight, keeping page
   order and caps. If the even re-split would violate a cap or empty a batch, keep the greedy
   split. This is the "attempt to chunk evenly" rule.
5. Deterministic: same input, same output. Order is preserved; the union of batches equals the
   input minus nothing (singletons included).

### `upscale/batch/BatchGeometry.kt` (pure)

`pageOffsets(pages, nativeScale)` returns each page's y offset and height in native pixels
(prefix sums, no rounding: offsets are exact multiples of `nativeScale`). Pure so the split
arithmetic is harnessed. The caps guarantee that `SimpleResampler.scaledDimensions` never clamps
a batch's native dimensions (each side <= 8192, pixels <= 16 MP), so the offsets are exact rather
than approximate. The per-page target-size wrap stays in the Android-side upscaler, so this file
keeps no Android dependency.

### `upscale/batch/DownloadBatchUpscaler.kt` (Android side of `:upscale`)

Owns bitmap work for one batch:

1. Decode each page with `PageBitmap.decodeBitmap`; a page that fails to decode leaves the
   batch.
2. Create one ARGB_8888 bitmap of `width x sum(heights)` and draw each page at its offset
   (`SRC_OVER` onto a transparent canvas preserves source alpha; drawing order is page order).
   Recycle each page bitmap after its draw.
3. Run the batch's chosen plan step through the backend's new native-pixel seam (below).
4. Recycle the stitched bitmap, crop each page from the native output at the exact offsets, then
   for each page apply the same no-op guard as `BackendOps` (target equals the original page
   size), rescale to its target size and encode with `PageBitmap.compressForCache`.
5. Recycle the native output after all crops are encoded.

A page that leaves the batch (decode failure, animated, plan skip) is returned as `null` and the
caller handles it singly. A batch that ends with fewer than two usable pages is not run as a
batch.

### Native-pixel seam in `upscale/native/UpscalerBackends.kt`

`BackendOps.runInference` splits into:

- `inferNative(bytes, target, infer): Bitmap?` - decode, compute native dimensions, call the
  session, return the native output bitmap without rescaling or encoding.
- `encodeFinal(nativeBitmap, target): ByteArray?` - rescale to target and compress.

`InferenceBackend.process` becomes `inferNative` + `encodeFinal`, so there is exactly one
inference path and the same `InferenceGate`, session cache, readiness and evict-on-failure
semantics. An internal `processNativePixels(request): Bitmap?` exposes the first half to the
batch upscaler in the same module. The NCNN and ORT sessions are unchanged.

The batch request uses the same `UpscaleRequest` shape with `background = true`, and the step's
`UpscaleTarget`. Because the batch is capped so that source x `nativeScale` <= 8192 and
<= 16 MP, the JNI's native checks pass.

### `UpscaleController`

New download-only entry point:

```kotlin
suspend fun upscaleDownloadPages(
    mangaId: Long,
    chapterId: Long,
    pages: List<DownloadPage>,  // pageIndex + original bytes, in chapter order
): List<ByteArray?>             // one per page; null = keep the original bytes
```

It reuses the existing gates:

1. `isEnabledForManga` once; if false, all null.
2. Per page: `UpscalePolicy.plan` on that page's own bytes and dims (the single decision site).
   Pages with an empty plan, or whose first step is not native, are excluded from batching and
   run through `upscaleDisplayBytes(DOWNLOAD)` in the fallback pass.
3. Group consecutive eligible pages whose first native step is identical (backend + model +
   format) and plan them with `BatchPlanner` using caps from that step's `nativeScale`.
4. Execute batches. On success, mark each page DONE and return its bytes. On failure, log it and
   run every page of the batch through `upscaleDisplayBytes(DOWNLOAD)` (the full chain,
   including simple fallback), exactly as today; the single path records the per-page outcome,
   so a batch failure is not double-counted in the status hub.
5. `UpscaleStatusHub` marks stay per page: RUNNING when a batch starts, DONE as each page is
   written, SKIPPED/FELL_BACK/FAILED as today.

The reader path (`upscaleDisplayBytes` for PAGER/WEBTOON/WEBGPU), `UpscalePageCache`,
`stepInFlight` and `PrefetchScheduler` are untouched.

### `DownloadUpscaleWork` (app)

Both `upscaleDirectory` and `upscaleArchive` gain one **measurement pass** over the image
entries (header-only bounds via a new stream overload of `PageBitmap.decodeBounds`, plus the
byte count where the container reports it: a file's length, 0 for an archive entry, so a CBZ
entry reads only its header through `reader.getInputStream(name)` and is opened a second time
only when it is processed), then process entries in order. A shared runner takes an ordered
entry list plus `open(name): InputStream` and `write(name, bytes)` lambdas so the directory and
archive paths cannot drift. Non-image entries are still copied untouched. `ReaderUpscaleGate`
checks and `ensureActive` stay around each batch.

### Resume across work restarts

WorkManager jobs have an execution ceiling (the OS stops them after 10-20 minutes), and a
chapter at tens of seconds per page can exceed it. A stopped run must continue, not start over:

- Both paths use a **scratch directory** of loose page files (entry names preserved), not a
  scratch CBZ. Resume is then "this name is already written".
- A marker file (`.upscale-resume`) stores a fingerprint - container length and mtime, entry
  count, summed known byte counts, entry-name hash, and the resolved upscale identity (model,
  native scale, plan scale, backend) - plus whether any page was upscaled. A mismatch wipes the
  scratch directory, so pages from another chapter or another model are never mixed. The
  identity is why `UpscaleController.downloadBatchIdentity` exists.
- The marker flips to "upscaled" only after an upscaled page is written, so a crash can at
  worst lose that claim, never invent it.
- The CBZ path writes the final encrypted archive from the scratch directory once, in the
  original entry order, and swaps it in; the scratch directory is deleted only after a
  committed swap. A cancelled run leaves it in place.
- The marker file is deleted before a directory chapter is swapped in (it is bookkeeping, not
  chapter content).

## Failure handling

| Failure | Behaviour |
|---|---|
| Page fails bounds/decode | Excluded from batches; single-page path keeps today's behaviour |
| Page is animated or plans to skip | Excluded; `upscaleDisplayBytes` records the skip |
| Batch inference fails (native error, OOM) | Its pages re-run singly through the full plan chain |
| Batch has < 2 usable pages | Never batched |
| Batch write fails mid-chapter | Worker fails as today; the tmp chapter is discarded and the original stays |

A reader that opens mid-batch waits for that one batch's inference to finish: a native call
cannot be preempted. `ReaderUpscaleGate` still prevents a new batch from starting while a reader
is open, and the caps bound a batch to a few short pages, so the wait is bounded. Accepted
trade-off.

## Memory

The caps keep a batch at or below one maximum-size page's existing cost: stitched source
<= 16 MP ARGB (64 MB), native output <= 16 MP (64 MB), one page bitmap during stitching, one
target bitmap during encoding. The stitched bitmap is recycled before splitting.

## Testing

- New `scripts/kotlinc-check/harness/UpscaleBatchPlannerHarness.kt`: same-width runs, cap
  enforcement at 2x and 4x, tail rebalance, exact fit, single page, mixed widths, a page larger
  than the caps, byte-cap binding, order and completeness of the union.
- `BatchGeometry` cases: offsets are exact at native scale, per-page target sizes match
  `SimpleResampler.scaledDimensions`.
- Existing `UpscaleControllerConcurrencyTest` and `UpscaleDownloadCacheHarness` must stay green
  (download still bypasses cache, writes and single-flight).
- On-device (required before done): download a chapter with upscaling enabled, confirm every
  page is upscaled, entry names/order are unchanged, the marker is set, and a forced batch
  failure falls back per page.

## Rollout

No preference key. The batch path is internal to download upscaling; if the planner produces
singletons the behaviour is exactly today's. `upscale/AGENTS.md` gains a short section on the
batch seam and its caps, and `RELEASE_NOTES.md` gets one user-facing line when it ships.
