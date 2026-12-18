# upscale/ Module (`:upscale`)

The standalone upscaling pipeline — the MTL-rewrite pattern applied to upscaling. **Not
flavor-gated**: `nomtl` builds get native inference too, because nothing here touches the
translation engine. One module, two halves: a pure-Kotlin spine (`upscale.*`) and the native
backends it drives.

## Layout

| Path | Purpose |
|------|---------|
| `src/main/kotlin/upscale/core/` | SPI surface: `UpscalerBackend`, `UpscaleRequest`, `UpscaleOutcome`, `Readiness`, `ReaderKind`, enums (`UpscaleMode`, `BackendPref`, `ModelFamily`, `UpscalePreset`, `SimpleAlgo`) |
| `src/main/kotlin/upscale/policy/` | `UpscalePolicy.plan(config, PolicyInput)` — THE single decision site: gates, scale clamping, backend ordering, fallback composition. `UpscaleConfig` is the immutable pref snapshot |
| `src/main/kotlin/upscale/identity/` | `UpscaleIdentity` — cache keys. v4 deliberately invalidates v3 entries whose channel order was wrong; any further semantic change must bump `KEY_VERSION` and explain why |
| `src/main/kotlin/upscale/status/` | `UpscaleStatusHub` — per-chapter page state machine (`PLANNED→RUNNING→DONE/FELL_BACK/FAILED/SKIPPED`), totals, `Event` flow (controller emits `Served`/`Failed`, not the mark* methods) |
| `src/main/kotlin/upscale/model/` | `UpscaleModelManager` — manifest (`app/src/main/assets/upscale_models.json`), verified downloads, ORT-probe-validated ONNX imports |
| `src/main/kotlin/upscale/native/` | `NcnnUpscalerBackend` (JNI), `OrtUpscalerBackend` (ONNX Runtime NNAPI/CPU), `SimpleUpscalerBackend` (resample), `DeviceProbe`, session base class |
| `src/main/cpp/` | `upscale_jni.cpp` — ported from yakuyomi-engine with `Java_upscale_native_NcnnUpscaler_*` symbols and background-priority scoping. NCNN prebuilts still come from the external/yakuyomi-engine submodule |
| `app/.../upscale/app/` | App adapter: `UpscalePreferences`/`UpscaleMangaStore` (pref keys byte-identical to the old stack), `PrefsUpscaleConfigSource`, `UpscaleBootstrap` (assembly), `UpscaleBindings` (Metro container), `UpscaleReaderBridge` (reader seam), `UpscaleAchievementObserver`, `UpscaleGpuBridge` (ArtCNN registration) |

## Rules

- **Models whose network crops a border need `padding >= borderCrop`.** Real-CUGAN (up2x/up3x
  denoise) and the waifu2x upresnet emit `scale*N − 2*scale*crop` per tile (measured: `out =
  2·in − 72` for the 2x models, `3·in − 84` for realcugan-3x; realesrgan anime is exact). The
  tile loop feeds `tile + 2*padding`, so padding below the crop makes every tile come back
  smaller than `core * scale` and compositing fails for the whole page — that was issue #155
  ("inference returned nothing", every page). `UpscaleModelSpec.requiredBorderPadding` carries
  the crop (input px/side); `UpscaleModelManager` rejects manifests that violate it, and
  `scripts/kotlinc-check/run-harness.sh UpscaleManifestHarness` pins the shipped manifest.
  When adding or bumping a model, re-measure by running the real net and set `padding` from
  the measurement — never from intuition.
- **ONNX external-data files must download under the filename embedded in the `.onnx`.**
  ORT resolves the data path relative to the model file; the app used to store
  `<name>.onnx.data` while the graph referenced the upstream filename, so the two ONNX models
  with external data could never open. The manifest now mirrors the embedded names
  (`realcugan-2x-denoise2x.onnx(.data)`, `realesrgan-anime-fast.onnx(.data)`). A fixed-shape
  ONNX (e.g. waifu2x's 90×90 export) cannot serve the tiler and must not be shipped as an
  artifact. Harness-pinned.
- **ONNX Runtime is pinned to 1.23.2 because its JNI wrapper is 16 KB-aligned.** The 1.20.0
  wrapper had 4096-byte `LOAD` alignment and failed on 16 KB devices even though the large ORT
  library was already aligned. `python3 scripts/test_onnx_elf_alignment.py` parses the resolved
  AAR's ELF headers for ARM64 and x86_64; run `:upscale:compileDebugKotlin` first when the AAR is
  not cached. Do not patch the ELF headers or turn off the app's incremental packaging.
- **Kotlin `internal external` JNI methods are module-mangled.** `nativeProcess` and
  `nativeDestroy` must keep their `@JvmName` annotations: without them the JVM looks for
  `nativeProcess$upscale`/`nativeDestroy$upscale`, which the C++ library does not export. Session
  creation and a successful `System.loadLibrary` are not proof of inference; ARM64 verification
  must run a real page. `NcnnJniAbiTest` pins the exact JVM names.
- **The spine never reads a pref store or an Android class.** `UpscaleConfig` + resolver
  lambdas in, plan out; that is what makes the policy assertable offline
  (`scripts/kotlinc-check/run-harness.sh UpscaleSpineHarness`, 60 assertions).
- **Plans are chains, not choices.** `plan()` returns every step that MAY serve the page
  (e.g. VULKAN→NPU→CPU→Simple); the executor records demotions and falls through. Never
  collapse to one step at plan time — availability is per-session and racy.
- **`RENDER_TILE` backends are display quality, not page pipelines.** The WebGPU ArtCNN
  sampler registers via `UpscaleGpuBridge` (settings/status see it) but byte plans never
  include it; `UpscaleController.useGpuTileSampler()` is the only consultation point.
- **Native inference failures are diagnosable from logcat.** The JNI bridge logs tile geometry
  and the failing stage (`extractor.input` / `extract` / composite) with tag `HouriUpscaler`, and
  the ORT session logs shape mismatches and the required vs. actual tile output; the Kotlin side
  logs the JNI result code. If a page still fails, those lines name the stage — do not add silent
  `return null`s back.
- **Download-time upscaling is durable and marked, not cached.** `DownloadUpscaleWork`
  (app module, enqueued after a chapter download commits) rebuilds the chapter beside the
  original - a directory or a rewritten CBZ with the same entry names and encryption - and swaps
  it in only when complete. `UpscalePreferences` records the upscaled chapter ids so
  `UpscaleReaderBridge` does not upscale them again at read time; clear that marker whenever the
  download is deleted or re-downloaded. Never route this through `UpscalePageCache`: it lives in
  `cacheDir`, expires, and keys on source bytes, so a rewritten page would hash as new and be
  upscaled twice. `ReaderKind.DOWNLOAD` therefore bypasses cache reads, cache writes AND the
  cache-key single-flight map: joining a reader's deferred let a reader cancellation abort the
  durable worker mid-chapter. Ordinary reader/prefetch sharing stays intact.
  `UpscaleDownloadCacheHarness` and `UpscaleControllerConcurrencyTest` pin all three boundaries.
  The scratch chapter, staged archive and backup of the replaced chapter are siblings of the
  chapter itself, so every delete or re-download path must remove them too
  (`DownloadScratch.artifactNames`): left behind, they double the storage and make the next swap
  fail forever. A backup directory can only be deleted by emptying it first - one provider call
  refuses a non-empty directory - so always delete through `DownloadScratch.deleteTree`, and
  restore a backup left by an interrupted swap instead of discarding it.
  The status hub's per-chapter page map is capped for the HUD, so a determinate progress ring
  must be fed by the producer's own count (`markProgress`), never by counting that map - it
  froze at the cap. And a chapter carrying the download-upscaled marker is left alone by every
  display path, prefetch included: `UpscaleReaderBridge.isUpscaleActive(mangaId, chapterId)` is
  that gate, so pass the chapter id wherever it is known.
- **Download batching keeps page identity.** `BatchPlanner` (pure) packs consecutive
  same-width pages under caps derived from the JNI's native limits (8192 per side, 16 MP on the
  NATIVE output, so a stitched source is at most 16 MP / nativeScale² and 8192 / nativeScale per
  side), and `DownloadBatchUpscaler` stitches them, runs one native step through
  `InferenceBackend.processNativeBitmap`, splits the native output at exact page offsets, then
  rescales and encodes each page exactly as the single-page path does. De-chunking is mandatory:
  `DownloadUpscaleWork` preserves entry names and order. A batch that fails falls back to the
  per-page chain, and a page that cannot decode or is animated never joins one. The reader,
  prefetch and page cache are untouched - batching exists only behind `ReaderKind.DOWNLOAD`.
  Download upscaling is **resumable**: the scratch chapter is a directory of loose pages
  fingerprinted against the chapter content and the resolved upscale identity, so a run the OS
  stops continues where it left off, while a re-download or a model change wipes it instead of
  mixing pages. `UpscaleBatchPlannerHarness` pins the packing, caps and split arithmetic.
- **MTL is decoupled by design.** `UpscalePreferences` has no `TranslationPreferences`
  dependency and no MTL gate; the per-manga toggle on MangaScreen shows whenever the global
  switch is on. Do not reintroduce the gate.
- **Enablement ladder order:** global switch → per-manga stored override → category overrides
  (any opt-in wins, else explicit opt-out) → default-for-new-entries. The per-manga override is
  tri-state: unset, true, or false. `Preference.isSet()` distinguishes an explicit false from an
  unset preference, so default-on cannot override a user's explicit opt-out. The global check
  returns before page-bound parsing or the category/database lookup.
- **Runtime planning is format-specific as well as accelerator-specific.** CPU/NCNN requires
  `ncnnAvailable`; CPU/ONNX requires `onnxAvailable`. x86 Auto therefore skips its absent NCNN
  runtime instead of recording the same expected demotion on every page, while ARM keeps NCNN.
  A runtime that exists but fails during session creation or inference still demotes and logs;
  the policy must never hide that genuine failure.
- **Channel order belongs to the exact model artifact, and the two sides must agree.** None of
  the shipped networks permutes channels internally, so an RGB input read back as BGR swaps red
  and blue - the blue-skinned bug. waifu2x, Real-CUGAN and Real-ESRGAN NCNN are all RGB-native
  (ncnn's own waifu2x/realcugan tools feed `PIXEL_RGB` on Android, neither param contains a
  permute layer, and Real-CUGAN's ONNX sibling of the same network is RGB); a model that genuinely
  needs BGR must declare **both** sides as 1. `UpscaleModelSpec` defaults to 0/0 so an undeclared
  model never gets a silent swap. `UpscaleManifestHarness` pins each family and the
  input==output invariant. Cache v5 is intentional: v4 had no channel-order identity and would
  otherwise keep serving the blue-skinned output written by the old config (v4 itself superseded
  v3 for the same reason on Real-ESRGAN).
- **Native inference must leave render/input headroom.** NCNN and ORT both use
  `upscaleNativeWorkerThreads` (`cores - 2`, capped at four), not `cores - 1`; the JNI bridge
  scopes the calling worker to background priority and restores it afterward. An inference that
  makes the reader faster by saturating every core is a user-visible regression.
- **Cache identity and encoding must agree.** `nativeKey` includes factor + modelId + preset +
  backend + format + artifact hashes; `simpleKey` includes algo + mode. Model/backend changes
  self-invalidate. `PageBitmap.compressForCache` returns PNG before trying WebP, so
  `UpscalePageCache.hasCompleteImageHeader` must accept the PNG signature as well as JPEG/WebP.
  Rejecting PNG deletes every ordinary cache entry on read and silently repeats the entire native
  inference; `UpscalePageCacheTest` covers PNG readback. Verify cache hits on-device when measuring
  speed — a screenshot cannot establish whether inference ran again.
- **Emulator CPU inference is not a hardware benchmark.** ARM64 translated execution took roughly
  a minute for one small NCNN page during the JNI investigation. Use the DecodeTrace outcome,
  backend/cache status, and output-byte inspection to establish correctness; do not extrapolate
  those emulator timings to a physical ARM device.
- **Prefetch obeys display enablement and shares work.** `executePrefetch` must check
  `isEnabledForManga` before invoking the byte provider; an opted-out reader must never build a
  native-inference backlog. `processStep` deduplicates a cache key across display and prefetch,
  writes the cache before releasing waiters, completes the deferred on every outcome, and removes
  failures so the next call can retry. `UpscaleControllerConcurrencyTest` pins opt-out gating,
  display/prefetch single-flight, and failure cleanup. The earlier restored-paged stall came from
  opted-out prefetch plus duplicate same-key work, not from the renderer's decode geometry.
- **A coroutine launched from `init` can run before the constructor returns.** Kotlin
  initializes properties in declaration order, so a collector that touches a property declared
  *below* the `init` block sees it as `null`. `PrefsUpscaleConfigSource` crashed the reader this
  way: `synchronized(categoryCache)` ran while `categoryCache` was still uninitialized, which is
  a `NullPointerException: Null reference used for synchronization`. Any state a constructor
  coroutine touches belongs above its `init` block.
- JNI work: check `upscale/src/main/cpp/CMakeLists.txt` — the NCNN archives resolve from
  `external/yakuyomi-engine/engine/src/main/cpp/ncnn`; there is deliberately still only one
  NCNN checkout.
