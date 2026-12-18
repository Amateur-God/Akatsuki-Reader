# app/ Module

The monolithic application module containing UI, domain, data services, and DI wiring. Organized by fork origin (4 package roots), not architectural layer.

## Package roots

| Root | Origin | Content |
|---|---|---|
| `eu.kanade.tachiyomi.*` | Original Tachiyomi | Activities, screens, widgets, DI, data services |
| `eu.kanade.domain.*` | Tachiyomi refactor | App-level domain interactors |
| `eu.kanade.presentation.*` | Compose migration | Compose screens, components, theme |
| `exh.*` | TachiyomiSY/ExHentai | E-Hentai, MangaDex, recommendations |
| `mihon.*` | Mihon upstream | Migration, upcoming, Shizuku |

## App identity: launcher icons and custom names (KMK)

`AppIconManager` (`data/personalization/`) owns the **exactly-one-enabled launcher alias**
invariant and runs `sync()` from `App.onCreate`. Android cannot change an installed app's icon or
label at runtime: the launcher reads both from the component it starts. Built-in icons are
therefore `<activity-alias>` entries in `AndroidManifest.xml`, all targeting `MainActivity`;
`MainActivity` itself carries no `MAIN`/`LAUNCHER` filter.

Adding a built-in icon means three edits, no behaviour code:

1. an `<activity-alias>` named `.ui.main.MainActivity<Name>` with its own `android:icon` and
   `android:roundIcon`, `android:enabled="false"`;
2. a mipmap resource for it (an `adaptive-icon` reusing `@drawable/ic_launcher_foreground`);
3. one `AppIconDefinition` entry in `AppIconCatalog.kt`, carrying its mipmap name, preview, and KMR label.

`AppIconManager` maps that resource-only catalog to `ComponentName`s; `AppIconCatalogTest` and
`AppIconResourceTest` keep the catalog, aliases, adaptive icons, and labels in sync. The default
Hyoukan artwork is **Frozen Book**. The `legacy_houri` choice deliberately retains the old pineapple
through dedicated `*_legacy` foreground/background/monochrome resources — do not replace those when
updating the default branding. Paper and the debug/beta variants use darker foregrounds for their
light backgrounds. The complete Frozen Book mark uses a shared **0.88 scale** and **1.5-unit downward
optical offset** in every vector and exported raster; preserve that sizing and visual centering rather
than bounding-box centering its individual shapes.

Arbitrary user images cannot replace the installed launcher icon — resources are immutable. The
custom path therefore pins a `ShortcutInfoCompat` launcher shortcut carrying the image and the
custom name (`pinCustomShortcut`), and the UI says so. Any built-in icon can instead be selected as
a direct-resource shortcut preset. Its stable catalog id lives in `pref_app_custom_icon_preset`;
preset selection never calls `apply()` or changes the enabled launcher alias. Shortcut artwork
precedence is valid preset → retained imported image → Glacier, and picking a new image clears the
preset. `customAppName` is also shown in `LogoHeader`.

**Never derive the alias package with `Class.getPackageName()`.** That is a Java 9 API Android's
runtime does not implement on some releases — on API 30 it throws `NoSuchMethodError: No virtual
method getPackageName() ... in class java.lang.Class`, and because `LogoHeader` resolves
`AppIconManager` during composition, it takes the More tab down with it. Use the class's own name
instead: `MainActivity::class.java.name.substringBeforeLast('.')` is available on every API level
and is exactly the package the manifest aliases sit in.

**The custom name is in-app only.** Android has no runtime API to rename an installed app's launcher
entry, and nothing in this code tries to: `customName` is a SharedPreferences string shown by
`LogoHeader` and used as the pinned shortcut's label. Never wire it into a future "rename the app"
attempt — the only supported path is another activity alias with its own fixed label. The picked
custom image is stored twice: `launcher_icon_source.png` (bounded to 1024 px, full aspect) and the
square `launcher_icon.png` derived from it, so the Crop/Fit choice can be reapplied without asking
for the image again.

## Discord RPC artwork (KMK)

`DiscordExternalAssetConverter` converts public cover/icon URLs through Discord's
`applications/{id}/external-assets` endpoint and supplies the returned `mp:external/…` path to
**both** `large_image` and `small_image`. Although Discord's generic activity docs describe raw URL
support, raw URLs are not reliable on this user-gateway RPC path. Do not pass them through as a
fallback, and do not treat the converter's returned `mp:` string as a JSON response: the old parser
did exactly that and discarded every successful conversion (issue #71).

The endpoint accepts the same raw user token used for the gateway. Cache successful conversions,
leave failures retryable, close responses, and never log tokens, cover URLs, or response bodies.
Incognito cover stripping must remain upstream of conversion so private artwork URLs are never
sent to Discord. The static Hyoukan artwork lives at
`.github/readme-images/app-icon.png` (1024 px) in `PineappleTwilight/hyoukan`.

## Baked-in Komga source (KMK)

`app/src/main/java/eu/kanade/tachiyomi/source/online/all/komga/` — a self-hosted Komga server
(https://komga.org) as a built-in source, registered in `AndroidSourceManager`'s builtins map under
`exh.source.KOMGA_SOURCE_ID` (no catalog extension needed; the Keiyoushi Komga extension
coexists — the app's Komga enhanced tracker accepts both FQCNs, so either source binds to it).

| File | Concern |
|------|---------|
| `Komga.kt` | The `HttpSource` + `TextSource` + `MixedContentSource`/`EntryTypeSource` + `EpubArchiveSource` + text capability interfaces; browse/chapters/pages REST; epub chapter routing |
| `KomgaClient.kt` | One OkHttp client: per-request `X-API-Key` interceptor + Basic `Authenticator` (never re-authenticates, never answers a foreign host's challenge), `Dns.SYSTEM` (Komga servers are often IP-addressed; DoH would break that) |
| `KomgaDto.kt` | kotlinx-serialization DTOs (server sends more; unknown keys are ignored) |
| `KomgaPreferences.kt` | Keys on the standard `source_$id` file; `serverBase()`/`displayName()` |
| `KomgaEpubAdapter.kt` | Downloads the EPUB to `cacheDir/komga/<bookId>.epub.cache` (keyed on the server's `fileHash`), then serves it through `EpubTextSource`/`EpubResourceServer` — the same stack as the local source's epub half |
| `DownloadableTextSource` (in `data/download/`) | The optional seam that lets a book chapter be **downloaded** as its source file instead of pages. Komga implements it; the downloader writes `<chapter dir>/book.epub`, and `DownloadedBookPageLoaderProvider` opens that file through `DownloadedEpubTextSource` so a downloaded book reads offline. Never wrap the result in CBZ — an EPUB in a CBZ is not a book |

**URLs are stored absolute** (`$server/api/v1/series/<id>`), matching the Keiyoushi extension's
storage format: the enhanced tracker GETs `manga.url` directly, and this source's library entries
interoperate with the extension's. Chapter urls carry the book id; `KomgaEpubAdapter.bookIdOf`
parses it out wherever it is needed.

**Delegated Komga (issue #69)**: when the Keiyoushi Komga extension is installed *and* the
"delegated sources" preference (`DelegateSourcePreferences.delegateSources()`, Settings → Advanced →
Developer tools) is on, `AndroidSourceManager.toInternalSource` substitutes `Komga(context, id, lang)`
under the extension's own source id — same id, same `source_<id>` prefs, same absolute urls, so
settings, library entries and the tracker carry over and EPUB books open in the book reader. Matched
on the extension's *package* (`KOMGA_EXTENSION_PACKAGE`). The switch is read at source-map build
time, so flipping it needs a restart.

**Entry typing**: `entryTypeOf` deliberately answers null (a series may mix books and comics);
`detectBookEntry` probes the book's `mediaProfile` — `EPUB` and *not* Divina-compatible means the
book reader claims the chapter, everything else goes to image pages. The host's explicit-user-first
precedence (`PageLoaderFactory.isBookEntry`) sits above both.

**Ported extension options (KMK).** The source's settings screen carries the Keiyoushi Komga
extension's options under the extension's own keys — `KomgaSettingKeys` in
`KomgaPreferences.kt` — because delegation substitutes this source under the extension's id and
reads the same `source_<id>` file: a value set in the extension applies here unchanged.
`Chapter name template` (`KomgaChapterNameTemplate`, pure) renders `{title}`, `{seriesTitle}`,
`{number}`, `{createdDate}`, `{releaseDate}`, `{size}`, `{sizeBytes}` with the extension's grammar
(`$` escapes a brace; an unknown placeholder is refused by the dialog). Its default is this
source's historical `{number} - {title}`, **not** the extension's `{number} - {title} ({size})`,
so an update does not append a file size to every existing chapter name; `{title}` alone is the
"remove the number prefix" setting. `Scanlator seperator` (the extension's spelling) joins
translator credits, `,` as `", "`. `Default libraries` narrows `getSeriesPage` with repeated
`library_id` parameters; its choices come from the `library_list` cache, filled by the screen's
"Reload libraries" row (or once on first open), never by a fetch during screen construction.

## Key directories

| Path | Purpose |
|------|---------|
| `eu.kanade.tachiyomi.ui.*` | Nav3 routes + screen composables; ViewModels in `ui/` |
| `eu.kanade.presentation.*` | Compose UI (screens, components, theme) |
| `eu.kanade.tachiyomi.di/` | AppModule, PreferenceModule |
| `eu.kanade.domain/` | DomainModule, KMKDomainModule, SYDomainModule |
| `eu.kanade.tachiyomi.data.*` | Infrastructure: backup, download, sync, track, coil |
| `exh/` | E-Hentai/ExHentai features (see exh/AGENTS.md) |
| `mihon/feature/` | Self-contained feature modules (migration, upcoming) |

## Library updates

`LibraryUpdateJob` delegates entry scheduling to the Android-free `LibraryUpdateScheduler`. Entries
from one source run serially and in queue order; different sources run concurrently, bounded at five.
Do not flatten the source groups into independently scheduled entries: overlapping challenges clear
or replace one another's `cf_clearance`, reopening the visible Cloudflare popup for every entry
(issue #121). `LibraryUpdateHarness` pins the scheduling contract without Gradle, and
`LibraryUpdateSchedulerTest` covers it in the unit-test suite.

## Global search and achievements

- Global search gives each source request a 30-second deadline through `requestGlobalSearchPage`.
  A timed-out or broken extension becomes an error row instead of remaining `Loading` forever;
  successful sources still publish independently. `GlobalSearchRequestTest` pins the deadline.
- A top-bar filter row must bound anything that fills its height. `VerticalDivider` fills its
  max height, and Scaffold measures the top bar with a bounded height (since #190), so a bare
  divider stretched the Global Search toolbar to the whole screen and hid every source row
  (issue #193). Give it an explicit height, e.g. `FilterChipDefaults.Height`.
- The Settings achievements catalogue splits cards into independent two-card `CustomPreference`
  rows. `PreferenceScreen`'s outer `LazyColumn` then composes only visible rows; never replace this
  with one `FlowRow` containing the whole catalogue, which also starts every off-screen animation.
  The active daily/weekly draw is ordered first with `orderActiveAchievementsFirst`, and
  `RotatingAchievementPoolTest` verifies epoch redraws and same-period stability.

## Dependency injection

Primary: **Metro** (`dev.zacsweers.metro`). `AppGraph` (`mihon/app/di/AppGraph.kt`) exposes typed accessors; resolve via `context.appGraph.x`, `globalAppGraph.x` (non-Context classes), or constructor `@Inject`. ViewModels: `@AssistedInject` + nested `@AssistedFactory` (`@ContributesIntoMap(AppScope)`), resolved with `viewModels<T> { graph.viewModelFactory }`. New bindings go through `@Inject` constructors / `AppBindings` — **not** Injekt.

Legacy Injekt modules (still loaded in `App.onCreate`, kept only for remaining keep-sites + the extension bridge — do not extend):
1. `PreferenceModule` – preference stores
2. `AppModule` – infrastructure singletons (DB, network, downloads)
3. `DomainModule` – core domain interactors + repos
4. `KMKDomainModule` – Komikku-only (library update errors)
5. `SYPreferenceModule` – SY/ExH preferences
6. `SYDomainModule` – SY domain (metadata, merge, feed)

## Screen pattern

Nav3 route + screen composable in `ui/`, Metro `ViewModel` in `ui/`, content composable in `presentation/`:
- `LibraryTab.kt` → `LibraryViewModel.kt` → `presentation/library/`
- `MangaScreen.kt` → `MangaViewModel.kt` → `presentation/manga/`
- `ReaderActivity` uses `ReaderViewModel` (AndroidX ViewModel)

## Controller delegation (2026-11 structural rewrite)

State-heavy ViewModels hold state, thin intent methods, and wire **controllers**; business logic
lives in the controller, which takes scope + dependencies + accessor lambdas and never an Android
Context of its own beyond what the concern needs. Conventions the splits established:

- Controllers sit beside their VM (`ui/library/controller/`, or flat in the same package:
  `ui/manga/ChapterActionsController.kt`, `ui/reader/ReaderImageActions.kt`,
  `data/download/DownloadFileOps.kt`); class + moved top-level helpers are `internal`.
- The VM constructs the controller once with `provide* = { … }` accessors for its own state,
  an `updateState`/`sendEvent` lambda for writes, and keeps public intent methods as one-line
  delegations so the screen-facing API never changes.
- Result types moved out of a VM become top-level in the controller's file and keep the old
  public visibility (interface members cannot be `internal`): `ReaderSetAsCoverResult`,
  `ReaderSaveImageResult`.
- Large composables split the same way by concern into co-located section files
  (`TrackInfoDialogHomeItems.kt`, `MangaScreenActions.kt`, `SettingsEhDialogs.kt`,
  `NovelFontPickerDialog.kt`): helpers become `internal`, marker islands (`// KMK`, `// SY`)
  move WHOLE — never cut an island open.
- Files assessed-and-left deliberately: `ReaderActivity`/`NovelWebViewer` (already
  concern-separated per their AGENTS.md, private-member coupling), `App.kt` (bootstrap
  linearity is the structure), DI assembly (`AppGraph`).


## Settings framework

Modular preferences with automatic UI wiring — full guide:
`app/src/main/java/eu/kanade/presentation/more/settings/framework/AGENTS.md`.

- Store base: `SettingKey`/`SettingsRegistry` (`core:common`); UI: `SettingDefinition`,
  `SettingRow`/`toItems`, `GenericSettingsScreen`; screen registry: `SettingsCatalog`.
- New setting = key in `*SettingKeys` + definition in `*SettingsHost` + host list entry.
- New screen = register in `SettingsCatalog.searchableScreens` AND `SettingsMainScreen.items`.
- Pilot: webhooks (`WebhookSettingKeys`, `WebhookSettingsHost`).

## Backup & restore

Code in `eu.kanade.tachiyomi.data.backup.{create,restore}`:
- Creation **streams too** (issue #129): `BackupStreamWrite` frames one field-1 entry at a time and
  `streamInInputOrder` bounds production to eight entries, so custom covers never accumulate into a
  library-sized `Backup` or encoded byte array. `BackupFileValidator.validate` is suspend and uses
  `decodeMetadata` plus `decodeEntries(...).collectTrackerSyncIds()` rather than `decode(uri)`;
  otherwise validation recreates the same OOM after the write. `BackupCreator` catches OOM separately,
  removes incomplete output on creation or validation failure, and reports it as an `IOException` with
  the original cause. Restore validation runs through `launchIO` and rethrows `CancellationException`.
- A restore **streams the file**: `BackupDecoder.decodeMetadata` walks the entries by length to
  count them and hands back everything else, and `decodeEntries(uri, include)` yields one
  `BackupManga` at a time, skipping rejected ones by length (`BackupReader.kt` walks the protobuf
  by hand; the wire format is unchanged, so old and new backups are both readable). Never call
  `decode(uri)` on a restore path — it materialises the whole library, which is the thing the
  streaming pass exists to avoid. `decode(uri)` is for the integrity check, which needs every
  entry's trackers.
- Entry order is a **classification**, not a sort: `restorePhaseOf` returns NEW / EXISTING / MERGED
  and `BackupRestorer` walks the file twice to realise it. Sorting would mean holding every entry
  to order it.
- `MangaRestorer.restore` takes a **list** and opens **one transaction for the chunk**, falling
  back to entry-by-entry in `BackupRestorer` if the batch throws. One transaction per entry was
  ~15 000 commits on a large library; see `restore`'s own comment.
- The per-entry fetch-interval recompute (schedule-less backups: every Mihon-format one) reads the
  **backup's own chapter list**, not the table — `FetchInterval.toMangaUpdate` takes the chapters
  as a parameter for exactly this caller; reading them back re-fetched every row just written.
- `PreferenceBackupCreator` snapshots `preferenceStore.getAll()` → typed `BackupPreference`
  list; always drops `__APP_STATE_`, drops `__PRIVATE_` unless user opts in.
- `PreferenceRestorer` type-switches values back; remaps category IDs; special-cases
  `LibraryPreferences`/`DownloadPreferences` category key sets + `SourcePreferences.PINNED_SOURCES_PREF_KEY`.
- Key renames require a `mihon.core.migration.Migration` (`MigrateUtils.replacePreferences`);
  backup files match on raw key strings, so framework `SettingKey` values must stay stable.
- Per-manga MTL/upscale toggles are the nullable `BackupManga` fields 619/620, not raw
  `…_$mangaId` preferences: a fresh restore assigns new ids. `restorePerMangaSettings` rebinds
  them to that id, and a missing legacy field must not clear an existing choice. Generic preference
  backup/restore excludes both relocated key families so an old id cannot land on an unrelated entry.
- Post-restore bookkeeping: `LibraryUpdateJob.startNow` is gated on `RestoreOptions.updateLibrary`
  (default **on**; UI row is `RestoreOptions.updateLibraryEntry`, rendered in its own section
  because it is a follow-up, not backup content — it never counts towards `canRestore()`).
  `restore()` folds the WAL in a `finally` (`DatabaseHandler.checkpoint()` — outside any
  transaction), `fromBooleanArray` reads WorkManager input with `getOrNull` fallbacks so stale
  input from an older build resumes instead of crashing, and the restore screen validates on
  `screenModelScope.launchIO` because the validation decodes the whole file.
- `restoreManga` flushes the partial `pendingEntries` chunk **after the second pass, before the
  merged entries**: `restoreEntries` clears the buffer in its `finally`, so a merged chunk
  written with a partial buffer still pending used to silently drop the tail of the library
  (everything when `entries.size % 250 != 0`) and stop the progress bar short of 100%.

## Database maintenance and recovery

- `DatabaseMaintenanceManager` never restores, renames, deletes or raw-copies the live database.
  A corrupt startup check opens `DatabaseRecoveryActivity`; accepting writes a pending marker and
  quits, and `App.onCreate` calls `restoreRequestedDatabase` before the graph can open SQLDelight.
  Do not move that restore behind a live driver or delete `-wal`/`-shm` while it is open.
- Rolling backups and `prepareSnapshot` use `VACUUM INTO` on the app's existing driver. SQLite
  produces the consistent snapshot; a WAL checkpoint followed by `File.copyTo` is not equivalent
  because later commits can race the copy. `DatabaseExporter` deletes the private snapshot afterward.

## Local download deletion (KMK)

`DownloadProvider.findChapterDirs` must resolve a local chapter's stored `manga/folder` URL even
when the title-derived manga directory is absent. That directory is only the preferred lookup;
falling back to the local-source root is what lets delete actually remove non-custom-root files.
Do not restore an early return before the local fallback.

## Library imports (KMK)

Resumable imports of another service's library export — MangaBaka today, any service through one
adapter. Code in `mihon/feature/libraryimport/` (app) + `tachiyomi/domain/importer/` (models,
repository interface, interactors); Settings → Data and storage → **Library imports**.

- **An import entry is a shell, never a manga row.** `ImportEntry` lives in the import session's
  JSON, not in `mangas`, so nothing can open it in the reader or list chapters for it. It becomes
  real only when the reader matches it to a source (`MigrateImportEntryUseCase`).
- **Generic by adapter.** `LibraryImportAdapter` (`data/`) parses one export format;
  `LibraryImportAdapters` is the registry. Adding a service = one adapter + a line in the registry.
  Parsed entries carry `trackingLinks` (`ImportTrackingLink`: app tracker id + remote id + state),
  so auto-tracking is not MangaBaka-specific.
- **MangaBaka ships two title shapes and both must parse.** The library API has a `series` object
  with `titles` as an array of `{title, language, traits}`; the site download (`schema_version: 2`)
  has no `series` at all, moves the series id to `source.mangabaka`, and writes `titles` as one
  `{primary, native, romanized}` object. `MangabakaExportTitles` (custom serializer) accepts both,
  and the importer resolves the id from either `series.id` / `entry.series_id` / `source.mangabaka`.
  The export is huge but every row is one of those two shapes; a new key there is ignored, not a
  reason to loosen the DTOs. The site export also omits covers: opening its session runs
  `ImportCoverEnrichment`, which looks up only missing covers through MangaBaka's public series
  endpoint and persists each through `SetImportEntryCover` / the repository's atomic entry update.
  Existing covers cost no request, failures leave the shell usable, and no whole-session save can
  overwrite a concurrent skip/import decision.
- **Persistence is one JSON file** (`ImportSessionStore`, `filesDir/library_imports/sessions.json`)
  behind `ImportSessionRepository`, written through a temp file + rename and mutated under one
  mutex. Resumability is the `importedEntryIds` / `skippedEntryIds` sets; re-importing the same
  export (same adapter + same entry-id list) continues the existing session instead of duplicating.
- **The migration flow is the import screens themselves**: session list → session
  (`ImportSessionScreen`, the "fake entries") → `ImportEntrySearchScreen` (a `SearchViewModel`
  subclass reusing `MigrateSearchScreen`) → `MigrateImportEntryDialog` → `MigrateImportEntryUseCase`,
  which fetches the target from its source, favorites it, marks chapters read up to the export's
  progress (recognized numbers only), copies the note, and inserts the tracking row **locally**
  (no upload — the next tracker refresh adopts the service's values). An existing track for that
  tracker is never replaced, and an entry already in the library keeps its `dateAdded`.

## Theme system

19 named color schemes extending `BaseColorScheme`. KMK adds cover-based dynamic theming via `DynamicMaterialExpressiveTheme`.

## Fork markers

All Komikku additions wrapped in `// KMK -->` ... `// KMK <--`. SY additions in `// SY -->` ... `// SY <--`.

## Conventions

- Logging: `xLogE()` / `xLog()` from `exh.log` for KMK code; `logcat {}` for Mihon code
- Preferences: `eu.kanade.domain.*.service.*Preferences`, keys centralized in co-located
  `*SettingKeys` (see `settings/framework/AGENTS.md`); new UI rows via `*SettingsHost` definitions
- Strings: `KMR` + `i18n-kmk/` for Komikku-only features
