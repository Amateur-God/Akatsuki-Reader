# WebGPU feature ledger

This is the parity record for the layered Mihon `3866a852` + renderer `60` port. Statuses are
**wired** (a live call site exists; Android/GPU behavior still needs device validation), **verified**
(wired and the named Android-free behavioral harness covers the policy), **upstream** (the canonical
implementation owns the behavior), **replaced** (a different named API owns it), or
**intentional-drop** (the old implementation is absent and its successor is named). No status alone
claims an on-device test or a Gradle build. The real bsan Phase 1 sweep is recorded below; renderer
sources additionally compile through `scripts/kotlinc-check/check-renderer.sh`, and JUnit files named
as policy evidence were not run by that script.

## App reader files

| Previous file / behaviour | Live disposition and proof | Status / evidence |
|---|---|---|
| `WebGpuViewer.kt` — wiring, chapters, navigation, lifecycle | `upstream/WebGpuViewer.kt` retains Mihon shells/navigation; reviewed KMK islands call `HyoukanWebGpuHooks`, restore, presentation, diagnostics and the Activity `Viewer` bridge | **wired** — `ViewerRegistry` constructs the viewer and `ReaderActivity` owns its lifecycle |
| `WebGpuViewerContinuous.kt` — strip, input, column width | `upstream/WebGpuViewerContinuous.kt` + `HyoukanWebGpuContinuous`; v60 `onViewport` drives selection/read-through | **verified** — `ColumnWidthHarness`; live `applyContinuousFeatureSettings` and preload call sites |
| `WebGpuPageModel.kt` — shells, stable keys, split-aware neighbours | v60 `ViewerPage.prev/next` and app `PageKey`; `HyoukanWebGpuPageWindow` watches list versions and retires stale shells | **replaced / wired** — `setChapters` calls the list watch; `WebGpuPageKeyTest` covers keys |
| `WebGpuPageCache.kt` — residency, split sync, distance eviction, adoption | Mihon's pinned-transition cache remains; `shrinkDecodedPagesForMemory` adds byte-budget eviction and identity-checked adoption | **wired** — cache/eviction call sites are live; `MemoryBudgetHarness` covers the byte policy, not Android residency |
| `WebGpuDecodeQueue.kt`, `PriorityDecodeQueue.kt`, `WebGpuDecodePriority.kt` | One `PriorityDecodeQueue` receives `decodePriorityOf`; direction and queue tie rules remain explicit | **verified** — `DecodePriorityHarness`, `DecodeQueueHarness` |
| `ChapterPreloadGuard.kt` | The live one-winner set is Mihon's `chapterPreloadsInFlight`; the old pure guard remains only as reusable policy, not falsely claimed as the call path | **replaced / verified policy** — `ChapterPreloadGuardHarness`; live set add/remove in `preloadChapterThenRetry` |
| `WebGpuStuckLadder.kt` | `startFeatureDecodeWatchdog` selects rate-limited REQUEUE/REBUILD/GIVE_UP; `recoverFeaturePage` retires shells so late native results cannot adopt | **verified** — `StuckLadderHarness`; live watchdog and recovery calls |
| `WebGpuViewerWorkers.kt` — pool, sweep, spinner, watchdog | Bounded decode pool (`decodeParallelismFor`, maximum two), one stream worker, watchdog and Compose loading page | **wired** — worker creation in `upstream/WebGpuViewer.kt`; `LoadingPolicyHarness` verifies the presentation policy |
| `WebGpuDecodePipeline.kt` — bytes to uploaded page | Mihon whole-file/stream decode plus feature validation, transforms, metadata, EXIF/pixel preparation, upload pacing and adoption | **verified policy / wired native path** — `DecodeBytePolicyHarness`, `ImageValidationHarness`, `ExifRotationHarness`, `SourceRequeryHarness`, `UploadGenerationHarness`, `UploadPaceHarness` |
| Byte ceilings and JXL admission from the old pipeline | `readPageBytesAtMost(memoryBudget.maxPageBytes())` stops an oversized read; `jxlByteLimitError` runs before enhancement | **verified** — `DecodeBytePolicyHarness`; live whole-file decode call sites |
| `WebGpuDecodeTrace.kt`, `WebGpuPagePipeline.kt` | `beginFeatureDecode`/`enterPipelineStage`/`finishFeatureDecode` retain bounded per-page traces and publish stage text to `ProgressPage` | **wired** — whole-file and streaming paths call the same trace; `DiagnosticsHarness` covers session aggregation |
| `WebGpuImageValidation.kt` | `PageBytesValidator.inspect` rejects malformed/non-image bytes before enhancement/native decode and supplies dimensions | **verified** — `ImageValidationHarness` |
| `WebGpuExif.kt` — all eight orientations | Original-byte metadata feeds the pure pixel transform before `Image` upload; dual-page rotate-to-fit shares the same path | **verified** — `ExifRotationHarness`; `WebGpuExifRotationTest` also exists |
| `WebGpuExtensions.kt`, `WebGpuBuiltinExtensions.kt` | Ordered, failure-isolated `applyByteTransforms`; `runPageDecodedExtensions` runs after adoption and receives original bytes | **wired** — both live call sites; `WebGpuExtensionsTest` covers ordering/isolation |
| `WebGpuTranslation.kt` — MTL replacement, compare, retry | Translation receives original bytes; `displayTranslationPage` selects compare/output at composition and `HyoukanWebGpuRuntime` owns translated images | **wired** — `runPageDecodedExtensions`, `displayFeaturePage`, `onFeatureImageCleanup` |
| `WebGpuSpread.kt`, `WebGpuSpreadMath.kt` | Mihon pairing plus tagged sides, shift/lone-page tracking, inversion and height-match scheduling | **verified policy / wired composition** — `SpreadMathHarness`, `WebGpuSpreadMathTest`; `buildSpreadPage` call sites |
| `WebGpuSpreadHeightMatch.kt` | Budget-gated original-byte ownership and bounded retries; output is composed without replacing the cached original | **wired** — `maybeScheduleSpreadHeightMatch`; spread math and memory harnesses cover its gates |
| `WebGpuZoom.kt` | `HyoukanWebGpuZoom` resolves original-size/fit/cutout/double-tap policy against v60 `ImageSingle` | **wired** — `applyWideZoomIfNeeded`/`applyFitModeAnchor`; `WebGpuZoomGeometryTest` covers geometry |
| `WebGpuConfig.kt` — preference registration/diff | `WebGpuSettingsBridge` maps existing keys to immutable Mihon snapshots; independent flows drive Hyoukan features | **wired** — bridge constructed by the viewer; upstream WGSL/sampler controls remain in `WebGpuViewerSettings` |
| `WebGpuViewerImageState.kt` — transitions, filters, HUD, offset | `HyoukanWebGpuPresentation`, `HyoukanWebGpuPerfHud`, upstream transition/theme slots and continuous position hooks | **wired** — `imageFilters` sync, Compose HUD and page-offset call sites |
| `WebGpuDarkModeFilter.kt` | Concrete v60 fullscreen `ImageFilter`, composed with brightness/contrast, grayscale, HLG, sharpen, LUT and user WGSL | **wired** — `HyoukanWebGpuPresentation`; `WebGpuFilterChainTest`; renderer offline type check |
| `WebGpuLutPresets.kt` | Existing LUT generation/parsing feeds v60 `FilterLut3d`; custom file parsing stays off the render thread and generation-gated | **wired** — `resolveHyoukanLut`; `WebGpuLutPresetsTest` |
| `WebGpuPlaceholderPages.kt` | **Replaced, not dropped:** v60 Compose error/transition pages plus the custom loading screen in `HyoukanWebGpuLoading`; eased rotating icon, always-visible percentage and stage text remain | **verified** — `LoadingPolicyHarness`; resource is master's `R.drawable.ic_houri` book/crystal vector, not the pineapple |
| Predicted placeholder geometry | Split/header `PredictedImageSize` constructs an aspect-preserving `ComposePageSize.Of`; mid-flight header validation replaces only the placeholder and preserves progress/stage | **verified** — `LoadingPolicyHarness`; live `reserveFeatureImageSize` and all `ProgressPage` construction paths |
| `WebGpuPageRefetch.kt` | `requeuePageThroughLoader` re-resolves a missing stream; `requerySuspectPage` allows one stable-key source requery. `HttpPageLoader.reloadPageFromSource` evicts segment+parent and resets Queue without double-enqueueing | **verified** — `SourceRequeryHarness`; both no-stream and invalid-byte call sites are live |
| `WebGpuMemoryMath.kt`, `WebGpuResourcePolicy.kt` | Shared tier/pressure arithmetic controls page bytes, decoded pixels, tile bytes, cadence and decode parallelism | **verified** — `MemoryBudgetHarness`, `DeviceMemoryHarness`, `UploadPaceHarness` |
| `WebGpuMemoryBudget.kt` | Android sampler publishes immutable snapshots used by the live decode/eviction paths | **wired** — `memoryBudget` consumers in decode, presentation and `HyoukanWebGpuMemory` |
| `WebGpuMemoryMonitor.kt` | `HyoukanWebGpuMemory` polls with foreground/idle cadence, applies decoded/tile budgets and calls `viewerState.onLowMemory` | **wired** — Activity start/stop/trim hooks and `applyMemoryBudget` |
| `WebGpuColumnWidth.kt` | Pure width policy feeds v60 `forceColumnWidth` | **verified** — `ColumnWidthHarness` |
| `WebGpuReadingPositionStore.kt` | Existing versioned store remains; app-owned `PageAnchor.kt` replaces renderer `PageAnchor` | **replaced / wired** — `WebGpuReadingPositionStoreTest`; save/load calls in `HyoukanWebGpuRestore` |
| `WebGpuRestore.kt` | Generation-scoped paged/continuous restore waits for real dimensions, uses v60 `ContinuousPosition`, and yields to user navigation | **wired** — `restoreContinuousAfterDecode`, `restorePagedZoomAfterDecode`, `invalidateFeatureRestore` |
| `WebGpuDiagnostics.kt` | Bounded session facts collect decode/draw/present/park/loss/recovery/eviction/budget data and export notable sessions | **verified policy / wired collection** — `DiagnosticsHarness`, `SessionHealthHarness`; `beginFeatureDiagnostics`/`closeFeatureDiagnostics` |
| `WebGpuHealth.kt`, `WebGpuHealthPolicy.kt` | Build-scoped diagnostic strike record only; no provider demotion | **verified** — `WebGpuHealthHarness`; `ViewerRegistry` never reads it as a gate |
| `WebGpuSessionHealth.kt` | `sessionVerdict` uses presented frames, drawn pages, parks and loss/recovery facts | **verified** — `SessionHealthHarness`; `WebGpuSessionHealthTest` |
| `WebGpuOffer.kt` | Switch → actual renderer availability/reinit only; no RAM or history latch | **verified** — `WebGpuOfferHarness`; `ViewerRegistry` call site |
| `WebGpuUploadGeneration.kt` | Generation sampled around upload rejects only rebuild-straddling images and requeues them | **verified** — `UploadGenerationHarness`; adoption call site |
| `WebGpuUploadPace.kt` | PowerVR-only delay/cooldown is applied immediately before upload | **verified** — `UploadPaceHarness`; upload call site |

## New upstream behaviour retained

| Mihon/v60 capability | Live layer / status |
|---|---|
| Decode-while-downloading, partial previews, cancellation and whole-file fallback | `upstream/WebGpuViewer.kt`, `DownloadStream`, `HttpPageLoader`; **upstream / wired**, with byte transforms deliberately choosing the complete-file path |
| Compose progress, error and chapter-transition pages | `upstream/ReaderChromePages.kt` plus canonical `eu/kanade/presentation/reader/ReaderError.kt` in manifest support files; **upstream**, with the reviewed custom-loading/stage overlay above |
| Animated pages and separate animation dispatcher | `upstream/WebGpuViewer.kt`; **upstream** |
| HDR and gain-map input | v60 `Image`, `Hdr`, upstream decode; **upstream / wired** |
| User WGSL image/tile filters and sampler configuration | `upstream/WebGpuShaders.kt`, `WebGpuViewerSettings`, local settings bridge; **upstream / wired** |
| Fast/final tile stage policy (`holdUntilFinal`) | v60 `ImageViewerState`; **upstream** |
| Streaming decoder input (`pushData`, `markComplete`) | `ca.mpreg:imagedecoder` and upstream loader; **upstream** |
| Native resize/trim/rotate/HDR and v60 WGSL/ref-cache design | renderer v60 plus reviewed hooks; **upstream / wired** |

## Renderer overlay and split implementation

| Subsystem | Live disposition and proof | Status / evidence |
|---|---|---|
| Device callback and observed-loss detection | `DeviceLossSignal`, `WebGpuDeviceRuntime`, `WebGpuRecovery`; retired adapters are not reused and stale callbacks cannot consume the new device's recovery | **verified policy / wired GPU path** — `DeviceLossSignalHarness`; renderer type check |
| `WebGpuRenderer.kt` base architecture | v60-shaped renderer with fenced delegates; immediate-address-space gate, per-frame releases, HDR latch, idle retry and surface lifecycle remain visible | **wired** — `check-renderer.sh` compiles all renderer sources; no old monolith remains |
| `WebGpuDeviceRuntime.kt` | Instance/adapter/device creation, native loading fallback, PowerVR compatibility, single authoritative generation and process-events pump | **wired** — renderer type check; `DriverWorkaroundPolicyHarness` |
| `WebGpuRecovery.kt` | Detach/recreate surface, rebuild device, fresh-instance rung, bounded backoff, abandon-and-rebuild listener notification and prewarm diagnostic | **verified policy / wired GPU path** — `SwapchainRecoveryHarness` |
| `WebGpuFrameDiagnostics.kt` | Bounded swapchain/failure results, validation-error accounting, presented/parked counters and guarded texture readback | **verified policy / wired GPU path** — `RenderProbePolicyHarness`, `DiagnosticsHarness` |
| `WebGpuDeviceCaches.kt` | Resets only transition snapshots and font family cache; pipeline-only resets are obsolete because generation-aware caches self-invalidate | **verified policy / wired GPU path** — `GenerationCacheHarness`; renderer type check |
| Generation-keyed GPU objects | `FormatKeyed`/`GenerationCache` use the renderer generation; transition and text samplers use `deviceCache`; directly retained `Font` atlases rebuild from CPU mirrors | **verified** — `GenerationCacheHarness`, `UploadGenerationHarness`; renderer type check |
| Surface/device rebuild ordering and deferred teardown | Old handles are abandoned after loss; live teardown follows v60; process events are pumped before deferred destruction | **wired** — `WebGpuRecovery`, `WebGpuDeviceRuntime`, renderer type check |
| Swapchain escalation and park accounting | Surface → device → fresh instance → park, with the first-frame idle delay and presented/parked counters | **verified policy / wired GPU path** — `SwapchainRecoveryHarness` |
| Chronological GPU operation trace | Bounded `GpuTrace` records allocation/upload/frame/validation operations and exports at close/loss | **wired** — renderer type check and diagnostics export call sites |
| PowerVR compatibility/readback/tile cache | `DriverWorkaroundPolicy`, `RenderProbePolicy`, `TileCachePolicy`; no invented GLES backend; PowerVR stays compatibility and skips dangerous readback | **verified** — `DriverWorkaroundPolicyHarness`, `RenderProbePolicyHarness`, `TileCachePolicyHarness`, `UploadPaceHarness` |
| Immediate shader parameters | v60 immediate buffers and `ImmediateAddressSpace` limit gate retained; no per-frame small uniform-write path restored | **upstream / wired** — renderer type check |
| Double-tap zoom/gesture gates | v60 owns gestures; Hyoukan only maps existing preferences and scale ceilings | **upstream / wired** — `WebGpuZoomGeometryTest` |
| `maxScaleAtHome`, zero-size/degenerate-scale guards | `HyoukanWebGpuZoom` resolves live fit/home bounds without the old 0.01 sentinel | **wired** — zoom call sites and `WebGpuZoomGeometryTest` |
| Continuous read-through/publication | v60 `onViewport` and `ContinuousPosition` plus app selection/restore gates; real-scroll publication remains mandatory | **wired** — `upstream/WebGpuViewerContinuous.kt`, `HyoukanWebGpuRestore` |
| Chained edges, snapped anchor, slot underlays | v60 continuous layout and app column/restore hooks own the still-applicable behavior; the old parallel page graph is not restored | **replaced / wired** — v60 `ImageViewerContinuousState` |
| Direct underlay/fallback and stencil-free paged pass | v60 page renderer plus `TileCoverage`; visibility must not rely on a false full-coverage answer | **verified policy / wired GPU path** — `TileCoverageHarness` |
| Tile cache byte budget and low-memory shed | `ImageViewerState.setCacheByteBudget`, `TileRenderer.onLowMemory`, fullscreen-pool shed and stable/cooldown recovery | **verified policy / wired GPU path** — `MemoryBudgetHarness`, `TileCachePolicyHarness` |
| Full mip chain/direct-path level selection | `ImageMipPolicy` retains full chains and scale-level selection, including PowerVR | **verified** — `TileCachePolicyHarness` links the real mip policy |
| Surface detach drain and pre-submit liveness | `detachSurface`, render-loop drain and device-lost checks precede native window teardown/submission | **wired** — `WebGpuRecovery`, `WebGpuRenderer`; renderer type check |
| Brightness/contrast, grayscale, HLG, sharpen, dark mode, LUT | v60 `ImageFilter`/fullscreen chain implementations, composed by `HyoukanWebGpuPresentation` beside user WGSL | **wired** — `WebGpuFilterChainTest`; renderer type check |
| ArtCNN | `ArtCnnImageFilter` implements v60 `ImageFilter` with C4F16 compute weights, scale 2, halo 8, RGBA16Float output and generation-aware pipelines | **verified policy / wired GPU path** — `ArtCnnPolicyHarness`; renderer type check |
| `ImageUtil.resize` / F16 downsampling | v60 native helpers remain the only resize path, fed by EXIF/rotate/downsample policy | **verified policy / wired native path** — `ExifRotationHarness`, `MemoryBudgetHarness` |
| Ref-counted native images, WGSL networks, Compose page host | v60 implementations retained; custom loading uses the Compose host rather than the old GPU sprite cache | **upstream / wired** — renderer type check, `LoadingPolicyHarness` |

## Intentionally dropped renderer implementations and successors

These files are absent deliberately. This table is the deletion audit, not a list of missing work.

| Old file | Disposition | v60/layer successor |
|---|---|---|
| `draw/Sprite.kt` | **intentional-drop** | `HyoukanLoadingScreen` on `ImagePage.Compose`; no per-device sprite upload/cache is needed |
| `renderer/Rescaler.kt` | **intentional-drop** | v60 `ImageUtil.resize`/`resizeF16` and native `Image` helpers |
| `renderer/DownscalerBox.kt` | **intentional-drop** | `Sampler.box()` and the v60 WGSL sampler network |
| `renderer/UpscalerCatmullRom.kt` | **intentional-drop** | `Sampler.catmullRom()` and the v60 WGSL sampler network |
| `renderer/UpscalerArtCnn.kt` | **intentional-drop** | `ArtCnnImageFilter`, a v60 `ImageFilter` using the original compute weights |
| `viewer/TileHud.kt` | **intentional-drop** | App-owned `HyoukanWebGpuPerfHud` Compose overlay |

Related but distinct replacement cases are also accounted for:

| Old file(s) | Disposition | Successor |
|---|---|---|
| `filter/FilterChain.kt` | **replaced** | `FullscreenFilterChain`, `ImageFilterChain`, `TilesFilterChain` and v60 `ImageFilter` composition |
| `reader/PageAnchor.kt` | **replaced** | App `PageAnchor.kt` + `WebGpuReadingPositionStore` + v60 `ContinuousPosition` |
| `reader/ReaderState.kt` | **replaced** | App `WebGpuViewer` and feature controllers; no parallel library session model |
| `reader/SettingsImpact.kt` | **replaced** | `WebGpuSettingsBridge` immutable snapshots and targeted feature collectors |
| `reader/SettingsProfile.kt` | **replaced** | `WebGpuSettingsBridge` + upstream `WebGpuViewerSettings` |

## v60 API adaptations confirmed by the real build

`bash scripts/bugsanitizer/run.sh --agent` first exposed the app-only mismatches that pure policies
and import scans could not type-check. The wave-1 correction run was **BUILD SUCCESSFUL in 4m29s,
rc=0** (`/tmp/opencode/bsan-phase1-api-wave1-fixed.log`), including both MTL/no-MTL Kotlin compiles
and both debug APK assemblies. These are the compatibility edits that made it green:

| Adaptation | Canonical source matched / local compatibility decision | Ownership |
|---|---|---|
| Navigation constructors | Mihon `ViewerNavigation.kt` and the five navigation classes at `3866a852` accept inversion/reversal. The fork's RectF-based base and `LNavigation`, `KindlishNavigation`, `EdgeNavigation`, `RightAndLeftNavigation`, `DisabledNavigation` now accept the same state with no-arg defaults, preserving pager/webtoon callers and their existing reversal handling | Fork-owned classes |
| Decode pop/eviction types | Mihon `WebGpuViewer.kt` decode loop/eviction at `3866a852`; the Hyoukan `PriorityDecodeQueue` can return null and stores reader pages, so pop is null-guarded and eviction removes only a `ViewerReaderPage` from that queue | KMK islands in `upstream/WebGpuViewer.kt` |
| Renderer companion references | v60 `library/.../renderer/WebGpuRenderer.kt` owns generation/adapter facts; the app copy imports `ca.mpreg.webgpuviewer.renderer.WebGpuRenderer` for the Hyoukan upload/device diagnostics | KMK import island in `upstream/WebGpuViewer.kt` |
| Vertical E-ink transition | v60 `TransitionBasic.kt` supplies `TransitionBasic.Vertical`; old-fork `TransitionNone.Vertical` behavior lives in new `TransitionNoneVertical`, delegating to that v60 geometry without editing upstream `TransitionNone.kt` | New renderer `extensionFiles` entry + fork-owned `HyoukanWebGpuPresentation.kt` |
| `PageState` / `SpreadPosition` | Both are nested declarations in canonical `WebGpuViewer.kt`; call sites import `WebGpuViewer.PageState` and `WebGpuViewer.SpreadPosition` explicitly | Fork-owned `WebGpuPageRefetch.kt`, `WebGpuSpreadHeightMatch.kt` |
| Downloaded-chapter source lookup | Canonical `ReaderChromePages.kt:isDownloaded` is retained, but the fork resolves its HTTP source through `ReaderViewModel.getSource()` instead of Mihon's `source` property | KMK island in `upstream/ReaderChromePages.kt` |
| `TapZonesItems` visibility | `internal`, exactly as in Mihon `ReadingModePage.kt` at `3866a852`; no other declaration was widened | Fork-owned `ReadingModePage.kt` |
| Live cache write return | Mihon has no equivalent legacy `ChapterCache.kt` path. The fork's `DownloadStream` caller ignores the return, so `putImageToCache` returns `File?` and null on the old cache-editor early return instead of throwing or changing download behavior | Fork-owned `ChapterCache.kt` |
| Decode watchdog receiver | Inside `scope.launch`, state lookup uses `this@startFeatureDecodeWatchdog`, not the lambda's `CoroutineScope`; no upstream equivalent exists for this fork-only watchdog | Fork-owned `HyoukanWebGpuDecodeObservability.kt` |
| Reader support imports | Canonical `ReaderError.kt` was added unchanged; `launchOrToast`/`toastIfNoActivity` match Mihon `ContextExtensions.kt`; `TapZonesItems` and the three required MR keys were verified. Absent `mihon.icons.*` became existing rounded Material icons, and the stale top-level `isDualPageMode` import was removed in favor of the member call | Support file + fork-owned adapters + KMK icon islands |
| Composite build coordinates and AGP | Upstream `settings.gradle.kts` exposes `:library`, whose build file publishes `ca.mpreg:webgpuviewer`; superproject substitution targets it. The managed catalog overlay pins upstream AGP 9.4.1 back to the superproject's 9.3.2 to prevent mixed-AGP resolution | Superproject settings + managed renderer catalog overlay |
| Build lint compatibility | `PageAnchor.kt` and `FeatureImageMetadata.kt` now match their single-class names; reviewed import islands use narrow ktlint suppressions and sorted imports; dangling KDoc markers became normal comments. No behavior changed | Fork-owned files / KMK islands |

## Couplings outside the WebGPU package

| Area | Current compatibility / evidence |
|---|---|
| `ViewerRegistry` | Provider order retained; `webGpuOfferFor` gates only on switch/availability; tile-cache request and diagnostics logged |
| `ReaderActivity` | Android `View` hosting, keys/generic motion, shift-spread, achievements and Activity memory/lifecycle hooks are live; master's whole-book progress/status-line additions are manually preserved |
| Preferences / settings UI | Existing Hyoukan keys remain; `ReadingModePage` exposes Hyoukan controls and upstream WGSL/sampler/fast/final controls through the local bridge. `launchOrToast`/`toastIfNoActivity` are ported into `ContextExtensions.kt`; the seven absent `mihon.icons.*` imports use the app's existing rounded Material icons, including extended `DragHandle` |
| `ReaderPage` / `HttpPageLoader` | `DownloadStream` coexists with split, retry, requery and per-URL download locks; source requery evicts defective cache bytes, not merely the URL |
| `ReaderChapter` / `ReaderViewModel` | Split indexes, saved-index coordinates and progress writes remain app-owned |
| Upscale / MTL | `UpscaleReaderBridge` and `MtlController` remain the only engine seams |
| Shared device memory | One `DeviceTier`/`MemoryPressure` vocabulary shared with `core:common` |
| Native loading / R8 | Official `androidx.webgpu` dependency and required keep rules retained; runtime has a direct-load retry |
| Master reconciliation | All noncolliding files from local master `0d1a5391a` match byte-for-byte; five collisions are content-merged, including `showBookProgress`, `LibraryUpdateHarness`, `CustomShortcutIconSourceHarness`, and the mode-only `run.sh` fix |
| Offline proof | `check_app_overlay.py` strictly resolves project imports and their dependency closure from 81 seeds (1,352 files, 7,863 declarations and 1,943 MR references in the final scan), with self-tests for missing imports and shared-resource generation; `run-harness.sh` executes that preflight plus the named pure policies. `check-renderer.sh` type-checks renderer sources; `sync.py verify` checks canonical/reviewed hashes, conflict markers, both layers' KMK boundaries and the schema-3 shared-i18n snapshot; `test_sync.py` covers both marker spellings, drift, dry-run, conflict, atomicity, two-layer merges and i18n boundaries. None substitutes for the real bsan build recorded above |
