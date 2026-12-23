# Akatsuki Reader

A fork of [Komikku](https://github.com/komikku-app/komikku). Everything runs in the app: extensions, Cloudflare
checks and chapter downloads.

Until December 2026 Akatsuki Reader was built on Hyoukan and used an Akatsuki Reader Server (a Suwayomi fork) as its
extension host. That state is kept at the tag `archive/hyoukan-akatsuki-final`.

## What Akatsuki adds to Komikku

- The Akatsuki theme (the default), icon and name. Installs as `app.akatsuki`.
- **FlareSolverr** for Cloudflare checks (Settings → Advanced), tried before the in-app WebView.
- **A visible Cloudflare challenge popup** for checks that need a person (a Turnstile checkbox).
- **Smart scanlator merge**: one chapter per number across scanlators, with priority and range rules.
- **Restore from a Hyoukan-based Akatsuki backup**, including library entries that lived on the old server.
- **Install missing extensions after a restore**, from the extension stores in the backup.
- **Recover reading progress** (Settings → Advanced): lists library entries whose older copy, left behind by a
  migration, was read further, and marks those chapters as read.
- Releases that follow Komikku automatically (below).

Planned: chapter upload to a small self-hosted archive server.

## Moving from the Hyoukan-based app

The old app is `app.akatsuki.nomtl`, so this one installs next to it with its own library:

1. In the old app, turn sync off, then make a backup (Settings → Data and storage), with app and source settings.
2. Install this app and restore that backup. The restore log lists what has no equivalent here.
3. Install the extensions it offers. Uninstall the old app once everything is as you want it.

A build with `-Pakatsuki.applicationId=app.akatsuki.nomtl`, signed with the same key, installs over the old app instead
and converts its data on the first start.

## Staying up to date with Komikku

`.github/workflows/akatsuki-sync.yml` runs every 6 hours. When Komikku publishes a release, it replays the Akatsuki
commits onto that tag. Whenever the branch head has no release yet, it builds, signs and releases
`v3.<Komikku versionCode>.N`; a push to `main` releases the same way. The in-app updater follows this repository's
releases.

If the replay conflicts, or upstream adds or changes a workflow, the branch is not rebased and an issue is opened with
the steps to fix it. That run fails without releasing; a push to `main` still releases, on the current Komikku base.
Upstream workflows are held back because they would run with this repository's secrets: review them, then allow them
with `.github/akatsuki/sync.sh --update-allowlist`, which rewrites `.akatsuki/workflow-allowlist`. Changes to our own
workflows need the same step, or the next sync stops at them.

### Database migrations

`49.sqm` and `50.sqm` are ours, and installed apps have already run them. When Komikku adds a migration with a number
we use, keep ours as it is and rename Komikku's to the next free number. If ours moved instead, installed apps would
run it a second time, crash on the columns it already added, and never run Komikku's. If Komikku's migration recreates
`libraryView` or `historyView`, make it create our versions. Check with `./gradlew verifySqlDelightMigration`.

### How a release is built

In this workflow the build never sees the signing key or a token that can write: Gradle runs in a read-only job, a
separate job that runs no Gradle signs the APKs, and only the last job can publish. (Upstream's own build workflows
do not work this way, which is one more reason to keep them disabled, below.)

### When a release fails

The next scheduled run (or Actions → Akatsuki sync and release → Run workflow) sees that the branch head has no
release tag and builds it again. While a rebase conflict or a workflow review is open, scheduled and manual runs stop
before building; then only a push to `main` releases, until the conflict is fixed.

The release step creates the release as a draft, uploads the APKs, and only then publishes it, which is when the tag
appears. A run that fails in between leaves a draft without a tag. The retry does not need it gone: it takes the next
version number, because the draft still counts as taken. Delete the stale draft afterwards (Releases → the draft →
Delete) to tidy up; deleting it before the retry lets the retry reuse its number.

The version is not Komikku's own: it has to sort above the Hyoukan-based releases (`v2.0.x.y`), both for Android and
for the in-app updater. The release notes name the Komikku base.

The app ID, name and version are set at build time by `app/akatsuki.gradle.kts`, so the fork never edits the
version lines upstream changes on every release.

### One-time GitHub setup

1. Make `main` the default branch: Settings → General → Default branch.
2. Add the repository secrets (Settings → Secrets and variables → Actions). Never paste their values in chat or in
   an issue.
   - `SIGNING_KEY`: your release keystore, base64-encoded (`base64 -w0 release.jks`). Keep using the same
     one: Android refuses an update signed with another key.
   - `ALIAS`, `KEY_STORE_PASSWORD`, `KEY_PASSWORD`: the keystore's alias and passwords.
   - `SYNC_TOKEN`: a fine-grained personal access token for this repository, with **Contents** and **Workflows**
     set to read and write. Required: every rebase rewrites the Akatsuki commits, and some of them add or change files
     in `.github/workflows`, which GitHub's own token is never allowed to push. Without it the sync fails at the
     push.
   - `GOOGLE_CLIENT_SECRETS_JSON` (optional): base64 of the Google OAuth client JSON for Google Drive sync.
3. Under Actions, disable the upstream Komikku workflows. They need Komikku's own secrets:
   - CI (`build_push.yml`), PR build (`build_pull_request.yml`, which signs in the same job as Gradle), Release
     Builder, Preview builders, Benchmark Builder
   - Codeberg mirror, Update website

## Rules for fork changes

- New code goes in `app/src/main/java/eu/kanade/tachiyomi/akatsuki/` (or `core/common/.../akatsuki/` for code the
  network layer needs).
- Edits to upstream files are kept small and marked, so rebases stay readable:
  - `// AK -->` … `// AK <--` around a block, or `// AK` at the end of a single line.
  - XML: `<!-- AK -->`.
- Strings go in `i18n-kmk/src/commonMain/moko-resources/base/strings.xml`, marked `<!-- AK -->`.
