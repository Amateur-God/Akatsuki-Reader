# core/common/ Module

Foundation module providing networking, security, storage, and shared utilities. No Android framework dependencies except `Context`.

## Network layer

**`NetworkHelper`** – OkHttp client factory with:
- Interceptor chain: `UncaughtExceptionInterceptor` → `UserAgentInterceptor` → optional logging → DoH resolver
- `CloudflareInterceptor`: WebView-based challenge solving. Recognizes `cf-mitigated: challenge`
  plus legacy challenge markers; requires a changed `cf_clearance`, not merely its presence. Read the
  previous value before removing it. Visible popup preference `show_cloudflare_solve_popup` defaults
  to true; disabled popups fall back to invisible WebView solving. The visible popup keeps unresolved
  page content hidden and presents only the isolated captcha once found; a loading indicator covers
  automatic challenges, and Expand is the explicit full-page fallback. Modular host: `CloudflareSettingsHost`.

**Visible challenge policy (issue #185)** – `CloudflareChallenge` (object) delegates to
`CloudflareChallengeRegistry`, which holds the session the popup renders:
- One session per host. Requests to the site already on screen join that session; a challenge for
  another site replaces it and fails the older request cleanly.
- A host stays blocked for `challengeCooldownMs` (60s) after its popup ended, so a site that
  challenges every page cannot open a popup per image. `CloudflareChallenge.markHealthy(host)`
  lifts the block as soon as a request for that host goes through.
- The popup resolves the session it was opened for (`finish(session, solved)`). A popup that was
  replaced by a newer one must never resolve that newer session.
- The injected script reports the widget bounds and whether the loaded page is a challenge at all
  (`CloudflareChallengePageSignal`); a challenge page is shown even when its widget is unreachable.
- The policy is Android-free and asserted offline by `scripts/kotlinc-check/harness/CloudflareChallengeHarness.kt`
  and the `core/common` unit tests.

**Clearance reuse under concurrency (issues #121, #181)** – `CloudflareClearance` decides what a
challenged request does with the site's `cf_clearance`:
- The clearance the request actually sent is read from the challenge response's own request
  (`response.request.header("Cookie")`), because OkHttp's bridge interceptor adds jar cookies only
  after application interceptors run — `chain.request()` carries no `Cookie` header to compare with.
- A stored clearance this request did not send is newer: another request solved the site while this
  one was in flight. Retry with it (`retryWithStoredClearance`) instead of deleting it and opening a
  second challenge for the same site. If that retry is challenged too, fall through and solve as
  before, so a bad clearance cannot fail a request that used to be solvable.
- Only when the stored value is the one this request sent (or there is none) does the interceptor
  delete it and solve. This compare-before-clear is what lets a library update overlap entries of
  one source again without reopening the #121 popup loop.
- Asserted offline by `scripts/kotlinc-check/harness/CloudflareClearanceHarness.kt` and
  `CloudflareClearanceTest` in `core/common`.

- KMK: MangaDex cover interceptor, download-with-resume (exponential backoff)
- 12 DNS-over-HTTPS providers in `DohProviders.kt`

**Key files:**
- `Requests.kt` – GET/POST/PUT/PATCH/DELETE builders
- `OkHttpExtensions.kt` – `Call.await()`, `Response.parseAs<T>()`, progress tracking
- `NetworkPreferences.kt` – DoH provider, user agent config

**`HttpException` extension ABI** – `code` must remain a plain Kotlin property with a `getCode()`
getter, never `@JvmField`. `app/proguard-rules.pro` also needs the unmodified
`-keep class eu.kanade.tachiyomi.network.HttpException { *; }`: the broad `allowoptimization` keep
otherwise lets R8 replace the getter with direct field access, and already-compiled extensions crash
with `NoSuchMethodError` when they handle an HTTP error (v2.0.0). `HttpExceptionAbiTest` pins both
the source getter and the shrinker rule; a separately compiled caller plus direct R8 is the repro.

## Security

**`SecurityPreferences`** – Biometric lock, secure screen, DB/CBZ encryption (SY)

**`CbzCrypto`** (in core:archive) – AES-256/128/ZipCrypto via Android KeyStore

## Preferences framework

**`tachiyomi.core.common.preference`** — 100% SharedPreferences, no Jetpack DataStore:

| Type | Role |
|---|---|
| `PreferenceStore` | Factory interface (`getBoolean/getInt/getString/…`, `getEnum`/`getLongArray` extensions) |
| `Preference<T>` | Reactive value (`get/set/changes()/stateIn()`); self-heals on type mismatch |
| `AndroidPreferenceStore` | Production impl (`@SingleIn @Inject`, default SharedPreferences + keyFlow) |
| `InMemoryPreferenceStore` | Tests/previews |
| `SettingKey<T>` | Single source of truth: exact storage key + default (new code, replaces inline literals) |
| `SettingHost` / `SettingsRegistry` | Feature key contributions; fail-fast duplicate detection; `isBackedUp()` mirrors backup filtering |

**Preference key conventions:**
- `__PRIVATE_` prefix: Excluded from backups
- `__APP_STATE_` prefix: Internal app state, not user-facing

Feature classes (`*Preferences`, one `fun foo() = store.getX(key, default)` per setting) and UI
hosts both reference the same `*SettingKeys` consts — keys must never drift. UI wiring:
`app/.../presentation/more/settings/framework/AGENTS.md`. Never rename a key without a
migration in `mihon/core/migration/migrations/`.

## Storage

**`FolderProvider`** interface + `AndroidStorageFolderProvider` (`/storage/emulated/0/<app_name>`)

**`DiskUtil`** – Disk space, filenames, `.nomedia`, media scan, hash

**`UniFileExtensions`** – `.extension`, `.nameWithoutExtension`, `.displayablePath`

## Shared utilities

| Utility | Purpose |
|---------|---------|
| `CoroutinesExtensions.kt` | `launchUI`, `launchIO`, `withIOContext` |
| `RxCoroutineBridge.kt` | RxJava 1 ↔ coroutines bridge |
| `ImageUtil.kt` | Image detection, splitting, rotation, background color |
| `Hash.kt` | MD5, SHA-256 |
| `StringExtensions.kt` | `chop()`, `truncateCenter()`, natural sort |
| `QuerySanitizer.kt` | Search query normalization |
| `UrlUtils.kt` | URL classification (online/local/embedded) |
| `LogcatExtensions.kt` | `logcat {}` wrapper |
| `Localize.kt` | Moko Resources string resolution |

### `tachiyomi/decoder/ImageDecoder.kt` — the SSIV tiled-decoder bridge (KMK)

Not a decoder of its own: a **binary compatibility class**. `com.github.tachiyomiorg:subsampling-scale-image-view`
compiles its `TilesInitTask` against `tachiyomi.decoder.ImageDecoder` and builds it from the page's
stream, so removing the old `image-decoder` artifact left the class missing and every page large
enough to tile crashed with `NoClassDefFoundError: Ltachiyomi/decoder/ImageDecoder;` (issue #91).
This file supplies exactly that ABI (`newInstance(stream, cropBorders, displayProfile)`,
`width`/`height`, `decode(Rect, Int)`, `recycle()`) over `ca.mpreg.imagedecoder.ImageDecoder`.
Crop-borders decodes the whole page once and trims with `Bitmap.cropBorders`, because upstream has
no native trim. **Do not delete it as dead code** — nothing in Kotlin references it, and R8 has a
keep rule for the same reason. If the SSIV fork is ever replaced by an upstream build that decodes
tiles through `BitmapRegionDecoder`, this class goes with it.

## Device memory (`util/system/DeviceMemory*.kt` + `AppMemoryMonitor.kt`, KMK)

The one place that answers "what is this device, and how much room is left right now". Three files,
split so the policy can be asserted offline:

| File | Owns | Testable offline |
|---|---|---|
| `DeviceMemoryClass.kt` | `DeviceTier` + the fold (`deviceTierFor`: RAM, vendor low-RAM mark, 32-bit ABI cap) | yes — `DeviceMemoryHarness` |
| `DeviceMemoryMath.kt` | `MemoryPressure`, headroom, tier ceilings, `shouldDowngradeToRgb565`, `jxlMaxDimension` | yes — same harness |
| `AppMemoryMonitor.kt` | `ActivityManager` reads, the published `Snapshot`, the RAM-gate bypass | no (Android) |

**Who samples, and when.** `AppMemoryMonitor.sample(context)` is the only method that touches the
system (a binder call). The image-loader factory — `App.newImageLoader`, invoked by Coil when the
first image is requested — calls it once to *prime* the snapshot. `sampleIfStale(context)` is the
per-image entry point — Coil's decoders and `ImageUtil.lowRamJxlMaxDimension` — and answers from the
published reading when it is younger than one second, re-reading only when it is not. That bounds the
live answer to one system read a second across all decodes and zero when the app is idle.

**There is no read-without-sampling accessor, on purpose.** A draft had `snapshot(context)` that never
sampled; the decoders' pressure checks then read a startup reading for the whole session — dead code
wearing a live API's clothes. If you find yourself wanting a free read on a hot path, the question to
ask is what decision the read is for: if the answer is "per image", use `sampleIfStale`; if it is "once
at startup", call `sample` there and keep the result.

**The static half is resolved once.** `totalMem`, the vendor low-RAM mark and the ABI do not change
during a process, so `static(context)` caches them behind a double-checked lock. Only the pressure
is re-read.

**Consumers, so a change here knows its blast radius:**

| Consumer | What it reads |
|---|---|
| WebGPU reader (`viewer/webgpu/`) | tier + pressure for its own decoded-page/tile ceilings |
| Coil (`App.newImageLoader`) | `imageCacheBytes`, `fetchParallelism` (the startup prime) |
| Coil decoders (JXL/AVIF/HEIF) | `sampleIfStale` → `shouldDowngradeToRgb565` |
| `ImageUtil.lowRamJxlMaxDimension` | `sampleIfStale` → `jxlMaxDimension` |
| MTL RAM gate | `isMtlSupported` (tier ≥ MEDIUM) |
| `DeviceUtil.isLowRamDevice` | the tier, for legacy callers |

**Do not reintroduce a device-size boolean.** `totalMem < 3GB` was the old answer everywhere, and it
was wrong in both directions: a 4GB phone the OEM marked low-RAM looked healthy, and a 12GB phone
that had gone TIGHT looked fine. Everything asks the tier or the live pressure instead.

**`is64Bit` and the 32-bit cap.** A 32-bit process shares ~3GB of address space across the Java heap,
the native decode buffers and the GPU's allocations, so `deviceTierFor` caps it at SMALL. That also
pins decode parallelism to one worker, which is the real reason the cap exists.

## Logging

- **KMK code:** `xLogE()` / `xLog()` from `exh.log` (XLog with safe pre-init fallback)
- **Mihon code:** `logcat {}` from `tachiyomi.core.common.util.system`
- **NEVER** use raw `android.util.Log`

## Conventions

- No Android framework dependencies except `Context`
- `InMemoryPreferenceStore` for tests/previews. It creates a fresh preference accessor on every
  `getString`/`getLong`/etc. call, so a value written through one accessor is not visible through a
  later accessor of the same key. Tests that read and write through a preferences wrapper must cache
  the accessor instances (or supply a small caching store) rather than assuming the production
  `AndroidPreferenceStore` behavior.
- Fork markers: `// KMK -->` for Komikku additions
