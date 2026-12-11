# Upscaler, WebGPU gating, and native ABI fixes

## Goal

Make native page upscaling execute correctly on ARM64, stop unavailable backends from being re-planned on x86_64, restore the documented enablement order, avoid disabling WebGPU streaming decode when upscaling is inactive for the current manga, and make the packaged ONNX Runtime load on 16 KB devices.

## Evidence

A deterministic local CBZ with 130 small (480x240) pages and a one-page minimised CBZ were opened in `WebGpuViewerContinuous` on the Pixel emulator. Models were installed and each page's per-manga switch was explicitly enabled unless the test says otherwise.

### x86_64 APK

- `libupscale_ncnn.so` is not packaged because `upscale/build.gradle.kts` deliberately builds NCNN only for ARM ABIs. ONNX Runtime is ready.
- Auto records NCNN demotions on every decode. With the ONNX-only plan, two additional pages served with **zero additional fallbacks and zero hard failures**, proving that ONNX inference works.
- The initial 130-page run showed long enhancement stalls, but a proper control was only possible after disabling the global switch.

### ARM64 APK through the emulator's `libndk_translation.so`

- The device exposes `x86_64,arm64-v8a`; the ARM64 APK installs and launches through mobile MCP.
- NCNN reports ready. Session creation succeeds, but every inference throws `UnsatisfiedLinkError` for `nativeProcess$upscale`; cleanup likewise fails for `nativeDestroy$upscale`.
- `upscale_jni.cpp` exports `Java_upscale_native_NcnnUpscaler_nativeProcess` and `...nativeDestroy`. Kotlin declares those two functions `internal external`, which mangles their JVM names with the module suffix. This is the direct cause of the repeated native inference failure.
- ONNX Runtime is unavailable in this translated ARM64 process for a separate reason: `libonnxruntime4j_jni.so` has 4096-byte `LOAD` alignment while the device page size is 16384. `readelf` confirms that the large `libonnxruntime.so` is already 16 KB-aligned; only the JNI wrapper is misaligned. The official 1.23.2 AAR has 16 KB `LOAD` alignment in both libraries on ARM64 and in the x86_64 JNI wrapper, and its Java API contains every ORT method/flag this project calls. Upgrading the prebuilt is therefore required rather than patching ELF headers or changing the app's faster packaging.

### Reader controls and performance

- With the per-manga switch visibly off and “new entries by default” on, enhancement still ran. `UpscaleMangaStore` returns only a Boolean, so an explicit false is indistinguishable from an unset preference and incorrectly falls through to the default.
- `UpscaleController.isEnabledForManga` also omits the global-first check and can spend time parsing page bounds before the policy rejects a globally disabled request.
- With upscaling globally off, the 130-page control reached page 25 in the swipe run and had a 37 ms median decode. With the broken opt-out, it reached page 8 and had a 14.6 second median decode.
- Tile-cache-on versus tile-cache-off controls were 37 ms versus 34 ms median decode. Renderer retiling is not justified by these measurements.
- `WebGpuExtensions.hasByteTransforms()` is static and true whenever the upscaler extension is installed, so `startStreamDecode` is bypassed even when upscaling cannot run for the current manga.
- The ARM64 NCNN output is a valid, non-black 1200x1800 PNG with opaque alpha and full-range RGB content. `PageBitmap.compressForCache` returns that PNG, but `UpscalePageCache.hasCompleteImageHeader` accepts only JPEG and WebP. Every cached PNG is therefore deleted on read, explaining repeated native inference on the same page; screenshot blackness is not usable as output evidence for the direct Vulkan surface.

## Approaches considered

1. **Chosen: targeted enablement, backend-policy, JNI ABI, streaming-eligibility, and official ONNX prebuilt fixes.** It addresses every reproduced defect without changing renderer geometry or locally patching native binaries.
2. Documentation only. Rejected: explicit opt-out, JNI linkage, and static streaming bypass remain broken.
3. Add x86 NCNN and retile the renderer. Rejected as unnecessary and disproportionate: ONNX already serves x86_64, the ARM failure is a symbol mismatch, and the tile comparison showed no meaningful regression.

## Design

### 1. Restore enablement semantics

- `UpscaleMangaStore` exposes a tri-state stored override: `null` when `Preference.isSet()` is false, otherwise the stored Boolean. Existing `isEnabled`, `toggle`, flow, backup keys, and UI behavior remain unchanged.
- `UpscaleConfig.perMangaEnabled` becomes `perMangaOverride: (Long) -> Boolean?`.
- A pure, Android-free enablement resolver evaluates in this order and stops at the first answer:
  1. global `enabled`; false means disabled;
  2. stored per-manga override;
  3. category override (any opt-in wins, otherwise explicit opt-out);
  4. default for new entries.
- `UpscaleController.isEnabledForManga` delegates to that resolver. `upscaleDisplayBytes` therefore returns before `PageBitmap.decodeBounds` for globally or explicitly disabled pages.
- The category lookup remains the only suspend/database leg and retains its existing memoization.

### 2. Plan only runtimes that exist

- `DeviceProbe` exposes separate NCNN and ONNX readiness values already present in its snapshot.
- `PolicyInput` carries `ncnnAvailable` and `onnxAvailable` beside the existing accelerator probes.
- `UpscalePolicy` checks both the accelerator and model format:
  - Vulkan/NCNN requires Vulkan;
  - NPU/ONNX requires NNAPI;
  - CPU/NCNN requires the NCNN runtime;
  - CPU/ONNX requires the ONNX runtime.
- Plans remain chains. A runtime that is present but fails during session creation or inference still demotes to the next step and records the failure. The change only removes known-dead steps such as x86 CPU-NCNN; it does not hide genuine failures or remove the simple fallback.

### 3. Align the NCNN JNI ABI

- Keep `nativeProcess` and `nativeDestroy` internal to Kotlin, but pin their JVM names with `@JvmName("nativeProcess")` and `@JvmName("nativeDestroy")` so they match the existing C++ exports. Changing the C++ names to a Kotlin module-specific mangled name would be brittle and is rejected.
- No inference, tiling, model, or cache-identity code changes. The test must prove actual ARM64 inference rather than treating `System.loadLibrary` or “ready” as success.

### 4. Make WebGPU streaming eligibility page-specific

- Add `suspend fun requiresWholeFile(context: WebGpuPageContext): Boolean` to `WebGpuExtension`, defaulting to the existing `transformsBytes` value so third-party/internal extensions retain their behavior.
- `UpscaleExtension` overrides it with `UpscaleReaderBridge.isUpscaleActive` for the context's manga.
- A suspend composition helper evaluates active extensions in order and short-circuits on the first whole-file requirement.
- `bypassStreamingForFeatures` takes the page and uses that helper. `startStreamDecode` becomes suspend; its existing call is already inside a suspend status collector, so streaming thread ownership is unchanged.
- Inactive upscaling therefore retains upstream streaming decode. Active upscaling still requires complete source bytes. The transform chain itself and cancellation/error isolation remain unchanged.

### 5. Ship a 16 KB-compatible ONNX Runtime

- Upgrade `gradle/libs.versions.toml` from ONNX Runtime 1.20.0 to **1.23.2**, the smaller of the two inspected official upgrades (1.23.2 and 1.32.0) whose ARM64 JNI wrapper has 16 KB `LOAD` alignment.
- Keep the project's existing `useLegacyPackaging = false`; there is no packaging performance regression to justify, and compressed packaging would not repair an incompatible ELF `LOAD` alignment.
- Verify ARM64 and x86_64 `libonnxruntime.so`/`libonnxruntime4j_jni.so` with `readelf`: every `LOAD` segment must be at least 0x4000-aligned.
- Keep the existing ORT session code. The 1.23.2 API includes `addNnapi(EnumSet)`, `CPU_DISABLED`, `getAvailableProviders`, `createSession`, and the `OrtSession.Result.get` methods used by the project; the real build and device inference are the compatibility verdicts.

### 6. Keep PNG cache entries readable

- Accept the eight-byte PNG signature in `UpscalePageCache.hasCompleteImageHeader`, alongside the existing JPEG and WebP checks. This does not change cache identity, file naming, pruning, or output encoding.
- Add `UpscalePageCacheTest` coverage proving that a PNG written by the cache survives readback and is not deleted. The new test fails before the signature fix and passes afterward.
- Verify the second load on-device comes from cache rather than repeating native inference; use output-byte inspection, not a Vulkan screenshot, to establish that the enhanced image has real content.

## Error handling

- No new silent `return null` paths are added to native inference.
- Genuine backend/session/inference errors retain their current logs and demotion behavior.
- Cancellation continues to propagate through the new suspend eligibility check.
- `UpscaleReaderBridge.isUpscaleActive` keeps its existing behavior: a controller/graph exception answers false. No new exception channel, extension registration change, or page-ownership change is introduced.

## Tests and verification

Write regression tests before implementation and watch the new cases fail on the old code where the seam permits it.

1. **Pure spine harness (`UpscaleSpineHarness`)**
   - Full global/per-manga/category/default matrix, especially explicit false with default true and global false with per-manga true.
   - x86-like input plans CPU-ONNX directly with no CPU-NCNN step.
   - ARM-like input retains NCNN; present-but-failing backends still compose fallback chains.
2. **App unit tests**
   - New `UpscaleMangaStoreTest`: unset/true/false/deleted override using an accessor-caching preference store.
   - New `NcnnJniAbiTest`: reflection asserts the exact JVM names `nativeProcess`, `nativeDestroy`, `nativeCreate`, and `nativeGpuCount`, with no `$upscale` suffix. This fails before the JNI annotation.
   - `WebGpuExtensionsTest`: default whole-file behavior, context-specific inactive/active decisions, ordering, short-circuiting, and switched-off extensions.
   - `UpscalePageCacheTest`: PNG output survives cache readback and remains on disk.
3. **Offline checks**
   - Inspect the resolved 1.23.2 AAR with `readelf`: ARM64 and x86_64 ONNX native libraries and JNI wrappers have no `LOAD` alignment below 0x4000. Use `javap` for the existing ORT calls and compile the real test suite to catch API drift.
   - `scripts/kotlinc-check/check.sh` on changed Kotlin files.
   - `scripts/kotlinc-check/run-harness.sh UpscaleSpineHarness` and the WebGPU-related harnesses.
   - `scripts/webgpu-upstream/sync.py verify` and its tests for the small upstream KDOC-island signature change.
4. **Required real build**
   - `scripts/bugsanitizer/run.sh --agent`, including Spotless, MTL tests, no-MTL test compilation, and debug APK assembly. A longer command timeout is used because the default 120 seconds interrupted the first run.
5. **On-device before/after matrix through mobile MCP**
   - The programmer replaced the emulator with an ARM64 image and wiped its data. Recreate onboarding, the local CBZ fixtures, model installation, and settings from that clean state rather than relying on the earlier x86 setup.
   - x86_64: no CPU-NCNN demotion; ONNX serves the one-page fixture with zero new hard failures.
   - ARM64: no `nativeProcess$upscale`/`nativeDestroy$upscale` errors; actual NCNN inference serves the one-page fixture and does not repeatedly recreate a failing session. The second load must hit the PNG cache instead of repeating inference.
   - ARM64 with the 1.23.2 prebuilt: no 16 KB `UnsatisfiedLinkError`; `OrtEnvironment` initialization succeeds and the ONNX-only plan serves the same fixture so both native backends are exercised.
   - The 130-page fixture is rerun with global off, explicit per-manga off with default on, and active upscaling. The explicit-off control should match the global-off path instead of spending seconds in enhancement.
   - A Keiyoushi-backed network chapter checks the log transition: inactive upscaling permits `Decoding while downloading`; active upscaling uses the complete-file path. If a source cannot be made reliable, that network-specific result is reported as unverified rather than inferred from the local CBZ.
6. **Documentation and release notes**
   - Update `upscale/AGENTS.md` with the internal-JNI naming rule and runtime-specific planning observation.
   - Update the WebGPU `AGENTS.md` with page-specific whole-file eligibility and the new enablement observation.
   - Add user-facing `RELEASE_NOTES.md` entries for the NCNN fix, ONNX 16 KB compatibility, opt-out fix, and streaming/performance improvement. No commit is created unless the programmer asks.

## Explicit non-goals

- Adding x86 NCNN prebuilts.
- Manually patching ONNX ELF headers, disabling the app's incremental packaging, or jumping to the newest 1.32.0 artifact when 1.23.2 already supplies the required alignment.
- Retiling or changing WebGPU geometry, mip policy, cache budgets, recovery, or page lifecycle.
- Treating backend readiness as proof of inference. Device verification ends only after a real page succeeds on each available native backend.

## Verification outcome

- Full `scripts/bugsanitizer/run.sh --agent` is green after the cache fix: Spotless, MTL unit tests, no-MTL test compilation, and both debug APK flavors. All 82 offline harnesses pass, including the 60-assertion upscale spine harness. The ONNX ELF alignment test passes for ARM64 and x86_64, and the WebGPU upstream verifier accepts the reviewed overlay.
- ARM64 NCNN: actual inference completes without the mangled-JNI error. A 64x64 one-tile fixture takes 4.35 s on first inference and 10–18 ms on cache reads. Its 128x128 PNG has opaque alpha and non-black, full-range RGB content.
- ARM64 ONNX Runtime 1.23.2: `libonnxruntime4j_jni.so` loads on the 16 KB device. The same fixture takes 3.63 s on first inference and 13–16 ms on cache reads. Its PNG also contains real non-black content. A larger 600x900 ONNX page completed in 295.9 s on the translated emulator; this is not a physical-device benchmark.
- Explicit per-manga opt-out with default-on: paged navigation reaches page 25 and decodes pages 0–27 with zero enhanced pages and zero upscale stalls. Continuous navigation reaches page 30 and decodes pages 22–32 with zero enhanced pages and zero upscale stalls; the enablement check takes at most 3 ms.
- Active continuous mode: cached enhanced pages return in 5–21 ms and the first uncached 720x1200 page completes in 35.1 s. The restored paged stall was traced to `executePrefetch` ignoring per-manga enablement and to display/prefetch repeating the same cache key. `executePrefetch` now checks enablement before fetching bytes, and `processStep` shares each keyed computation across both callers. `UpscaleControllerConcurrencyTest` fails on the old behavior (two opted-out fetches and two same-page computations) and passes after the fix, including failure cleanup.
- Keiyoushi MangaDex: an explicitly disabled 28-page network chapter logs `Decoding while downloading`. A different uncached 32-page chapter with upscaling enabled waits for complete bytes and enters enhancement, with no new streaming log. This verifies both sides of the page-specific streaming gate.
- Final x86_64 device execution was not rerun after the PNG cache fix; x86 planning remains covered by the pure policy matrix and the ONNX AAR is covered by the ELF test.
- x86_64 emulator, 2026-12-11: with the PNG cache fix installed the upscaler status panel reported `Served 10 · 4 from cache`, so PNG entries now survive readback; inference remains ~150 s per page under emulation. Continuous WebGPU reading scrolled from chapter 256 to 253 with no crash or device loss. A `CopyTextureToBuffer` validation error (page textures lacked `CopySrc`) was found in the RenderProbe readback and fixed.
