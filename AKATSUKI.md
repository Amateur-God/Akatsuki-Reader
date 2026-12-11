# Akatsuki Reader

A fork of [Hyoukan](https://github.com/PineappleTwilight/hyoukan) that uses an
[Akatsuki Reader Server](https://github.com/Amateur-God/Akatsuki-Reader-Server) (a Suwayomi fork) as its extension
host. It installs alongside Hyoukan (`app.akatsuki`).

## How it works

- **Extensions live on the server.** Every server source shows up in Browse as a normal source: popular, latest,
  search, filters and source settings all run on the server. You don't install extensions in the app.
- **Add to library.** Adding a manga from a server source adds it to the server library, and the server downloads
  every chapter. Removing it removes it from the server too. You can turn that off.
- **Reading.** Pages come from the server's downloaded copy. Download chapters in the app as usual to read offline.
- **Cloudflare.** The server uses FlareSolverr, which it installs and updates itself. When FlareSolverr can't pass a
  check, the app shows the site from the server's own browser, so the clearance cookie works for the server.
  - If you're using the app at the time, it opens straight away.
  - If a background server download hit the check, you get a notification.
- **Priority and dedupe.** Hyoukan's scanlator filter, chapter dedupe, merged entries and duplicate finder work
  unchanged, because server sources are ordinary sources.
- **Akatsuki Server source.** Its settings screen holds the connection settings. Browsing it lists the server library.

## Setup

1. Install the server (see its `AKATSUKI.md`).
2. In the app, open Browse → **Akatsuki Server** → settings (gear icon).
3. Enter the server address, username and password, then tap **Test connection**.
4. The server's sources appear in Browse within a few seconds.

## Staying up to date with Hyoukan

`.github/workflows/akatsuki-sync.yml` runs every 6 hours. When Hyoukan publishes a release, it replays the Akatsuki
commits onto that tag, then builds, signs and releases `v<hyoukan-version>.N`. The in-app updater follows this
repository's releases. If the replay conflicts, nothing is released and an issue is opened with the steps to fix it.

The app ID, name and version are set at build time by `app/akatsuki.gradle.kts`, so the fork never edits the
version lines upstream changes on every release.

### One-time GitHub setup

1. Make `akatsuki` the default branch: Settings → General → Default branch.
2. Add the repository secrets (Settings → Secrets and variables → Actions). Never paste their values in chat or in
   an issue.
   - `SIGNING_KEY`: your release keystore, base64-encoded (`base64 -w0 release.jks`).
   - `ALIAS`, `KEY_STORE_PASSWORD`, `KEY_PASSWORD`: the keystore's alias and passwords.
   - `SYNC_TOKEN`: a fine-grained personal access token for this repository, with **Contents** and **Workflows**
     set to read and write.

   To create a keystore:
   ```
   keytool -genkeypair -v -keystore release.jks -alias akatsuki -keyalg RSA -keysize 4096 -validity 36500
   ```
   Keep `release.jks` safe. Every future update must be signed with it.
3. Under Actions, disable the upstream workflows:
   - Release Builder, Auto release
   - Preview builder, PR builder
   - Sync extensions, TODO → Discord

   They need Hyoukan's secrets and environments.

### Rules for fork changes

- New code goes in `app/src/main/java/eu/kanade/tachiyomi/akatsuki/`.
- Upstream files only get one-line hooks marked `// Akatsuki`:
  - `App.kt`
  - `AndroidSourceManager.kt` (two lines)
  - `AndroidManifest.xml` (activity entry)
  - `AppUpdateChecker.kt` (release repository)
  - `app/build.gradle.kts` (`apply(from = "akatsuki.gradle.kts")`)
