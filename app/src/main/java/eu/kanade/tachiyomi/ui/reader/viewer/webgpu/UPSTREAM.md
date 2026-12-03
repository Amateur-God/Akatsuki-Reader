# WebGPU upstream contract

This reader is a **layered port**, not a fork of Mihon's reader implementation copied wholesale and
then edited everywhere. The canonical bases are:

| Surface | Canonical source | Pinned revision |
|---|---|---|
| Mihon app reader | https://github.com/mihonapp/mihon | `3866a85205811c76960fca5dfce31d67047d17f4` (`Bump webgpuviewer to 60 (#4380)`) |
| Renderer | https://github.com/mpreg-ca/webgpuviewer | tag `60`, commit `10f716a2abc6f4d4e157a4a594bc6d71dd68556f` |

The previous implementations remain in Git: superproject `7fb502115b57861e7d9b352e64a7886ee6dada21`
and renderer `b057edfce3c2d31f34fa1e4a8d53de0e99b1ac03` (`origin/master` in the submodule).

## Boundary

- `upstream/` contains the Mihon WebGPU reader files. Their package names deliberately remain
  `eu.kanade.tachiyomi.ui.reader.viewer.webgpu`; the directory is a provenance boundary, not a
  Kotlin package boundary.
- Small KMK hook islands are the only intended edits in those files. Hooks delegate to sibling
  controllers and pure policy files outside `upstream/`. Both existing spellings are valid: line
  comments `// KMK -->` / `// KMK <--`, and a KDoc ` * KMK -->` opening closed by `// KMK <--`.
- Everything Hyoukan-specific lives outside `upstream/`: settings/Activity adaptation, scheduling,
  decode preparation, residency, position restore, translation, memory, diagnostics and presentation.
- `external/webgpuviewer-houri` starts at renderer tag 60. Renderer extensions use the same rule:
  independent policy/implementation files plus small, documented call-site islands in upstream files.
- Existing Hyoukan preference keys and user-visible behaviour are compatibility contracts. New Mihon
  preferences use Mihon's keys; a bridge maps them without migrating or reusing a key for a different
  meaning.

The composite substitution in the superproject `settings.gradle.kts` maps `ca.mpreg:webgpuviewer` to
upstream `:library`; the old fork-only `:webgpuviewer` project no longer exists. Upstream
`library/build.gradle.kts` publishes exactly `coordinates("ca.mpreg", "webgpuviewer", tag)`, and the
explicit substitution is version-insensitive so later upstream tags keep using the local project.
The managed renderer `gradle/libs.versions.toml` overlay pins AGP to the superproject's version
(currently 9.3.2 rather than upstream 9.4.1), because Gradle rejects mixed AGP versions in one
composite. Re-check both coordinates and AGP compatibility on every renderer update.

`FEATURE_LEDGER.md` records the disposition and verification for every old feature file and renderer
subsystem. A feature is never silently dropped: it is marked **upstream**, **port**, **replace**, or
**obsolete**, with evidence and tests.

## Verification and reviewed-overlay hashes

`scripts/webgpu-upstream/manifest.json` is schema 3. Every managed file has a `baseSha256` (the
canonical object at the pin) and an `overlaySha256` (the reviewed local file, including KMK islands
and any deliberate structural edit). Independent extension files are listed separately; they are
not overwritten by an upstream merge.

The shared i18n base is pinned as a third layer over
`i18n/src/commonMain/moko-resources/base/strings.xml`: `i18n.names` lists every `MR.strings` name
the pinned Mihon revision declares there, and `i18n.absentFromFork` records a reason for each one
this fork deliberately does not declare — a pruned feature, a string `KMR` owns instead, a
preference this fork never shipped. An upstream name with no recorded reason fails `verify`, so an
unported string cannot slip through the way `no_app_found` did.

```bash
# Offline: reviewed local hashes, support-file presence, renderer tag/ancestry, conflict markers
# and shared-i18n parity against the recorded upstream snapshot.
python3 scripts/webgpu-upstream/sync.py verify

# Additionally read both canonical checkouts, verify base hashes, enforce KMK boundaries in BOTH
# Mihon and renderer managed files (including both marker spellings), and re-read pinned i18n.
python3 scripts/webgpu-upstream/sync.py verify \
  --mihon-dir /path/to/mihon --renderer-dir /path/to/webgpuviewer

# After an intentional reviewed hook edit, bless exactly the current overlay bytes.
python3 scripts/webgpu-upstream/sync.py refresh          # dry run; changes neither files nor hashes
python3 scripts/webgpu-upstream/sync.py refresh --write

# Re-record the i18n snapshot (dry run first; --write records what it found).
python3 scripts/webgpu-upstream/sync.py i18n-snapshot --mihon-dir /path/to/mihon
python3 scripts/webgpu-upstream/sync.py i18n-snapshot --mihon-dir /path/to/mihon --write
```

`refresh --write` refuses conflict markers. Any local edit to a managed file makes `verify` fail
until it is reviewed and refreshed, so formatting a file or accidentally flattening a hook cannot
pass silently. Canonical verification requires every nonblank added/replacement line in **both**
Mihon and renderer managed files to be inside a balanced KMK island. The checker recognizes line
comment markers and the KDoc-opening/line-comment-closing form; the renderer has 188 previously
unfenced lines (176 substantive plus brace/import noise) explicitly reviewed in 105 added islands,
leaving zero non-island additions. New fork-owned files have no canonical counterpart and stay out
of that per-line comparison. Renderer pins name the canonical tag/commit, not the fork's eventual
overlay commit: the pin must be an ancestor of renderer HEAD, so later local overlay commits are valid.

The i18n layer fails `verify` when an upstream name is neither declared nor given a reason, when a
recorded reason went stale (its name was dropped upstream, or the fork now declares it), when a
name is declared twice — including a dotted name and its underscore form, which moko-resources
would generate as a single property — and when the snapshot's revision no longer matches the pin.
`i18n-snapshot --write` records new names and prunes reasons that no longer apply; the names it
cannot decide are printed and keep `verify` failing until they are ported or their absence is
recorded. `KMR`/`SYMR` are out of scope: they are fork-only namespaces with no Mihon pin.

## Updating to a new upstream revision

1. Pick matching Mihon and renderer revisions. Mihon's `gradle/libs.versions.toml` is authoritative
   for the renderer tag it ships.
2. Dry-run the three-way merge for either or both layers. It validates every canonical base and
   reviewed local overlay before writing anything:

   ```bash
   python3 scripts/webgpu-upstream/sync.py merge \
     --mihon-dir /path/to/mihon --revision <new-mihon-revision> \
     --renderer-dir /path/to/webgpuviewer --renderer-revision <new-renderer-revision> \
     --renderer-tag <new-tag>
   ```

3. Inspect the dry run, then repeat with `--write`. Each managed file is merged as old canonical
   base + reviewed local overlay + new canonical base, never copied directly over the local file.
   Writes are atomic within a layer: an invalid pin or unreviewed edit in a later file leaves all
   earlier files untouched. Conflict output is written for resolution, but that layer's pin/hashes
   do not advance and `refresh` refuses the result until conflicts are resolved. A conflict-free
   Mihon write also re-records the i18n snapshot from the new revision, printing every name it
   cannot decide; those stay failing `verify` until they are ported or given a recorded reason.
4. Resolve conflicts in the hook islands, not by copying feature code back into an upstream file.
   Review the ledger and upstream notes for renamed APIs, lifecycle changes and newly native
   equivalents. Refresh only the intentionally reviewed overlays.
5. A renderer overlay merge advances the canonical pin before renderer HEAD contains that new
   upstream commit. Integrate the corresponding upstream history in the renderer checkout after
   reviewing the merged files; `verify` deliberately reports the missing ancestry until then. Do
   not move the superproject gitlink accidentally while doing this.
6. Run `scripts/kotlinc-check/check_app_overlay.py`, `scripts/kotlinc-check/run-harness.sh`,
   `scripts/kotlinc-check/check-renderer.sh`, `python3 scripts/webgpu-upstream/test_sync.py`, and the
   real `sync.py verify` command above. The app-overlay gate strictly resolves project-local imports
   and their transitive source closure; it catches absent support files/helpers but does not replace
   an Android/Compose build. `run-harness.sh` also executes this preflight automatically. When a
   build is explicitly requested, additionally run the repository's normal
   `scripts/bugsanitizer/run.sh` verification.
7. Update this document, the manifest and `FEATURE_LEDGER.md` in the same change.

The exact machine-readable file map lives in `scripts/webgpu-upstream/manifest.json`.

## Non-goals

- Do not migrate the entire Hyoukan reader Activity or all legacy viewers to Mihon's Compose Viewer
  and settings architecture merely to make WebGPU fit. The compatibility seam belongs at this edge.
- Do not replay hundreds of historical renderer commits mechanically. Port behaviour against v60,
  retaining upstream replacements and dropping only code proven obsolete by the new architecture.
- Do not reintroduce a degraded-session health latch that silently demotes later readers to a legacy
  viewer. Health records are diagnostic; the high-quality switch and actual renderer availability
  are the only provider gates.
