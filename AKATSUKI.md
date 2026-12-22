# Akatsuki Reader

A fork of [Komikku](https://github.com/komikku-app/komikku). Everything runs in the app: extensions, Cloudflare
checks and chapter downloads. Downloaded chapters, their metadata and reading progress can be pushed to a small
self-hosted archive server.

Until December 2026 Akatsuki Reader was built on Hyoukan and used an Akatsuki Reader Server (a Suwayomi fork) as its
extension host. That state is kept at the tag `archive/hyoukan-akatsuki-final`.

## What Akatsuki adds to Komikku

Available now:

- The Akatsuki theme (the default), icon and name. Installs as `app.akatsuki`.
- Releases that follow Komikku automatically (below).

Being ported from the Hyoukan-based app, one change at a time:

- **FlareSolverr** for Cloudflare checks (Settings → Advanced), tried before the in-app WebView.
- **A visible Cloudflare challenge popup** for checks that need a person (a Turnstile checkbox).
- **Scanlator dedupe**: one chapter per number across scanlators, with priority and range rules.
- **Restore from a Hyoukan-based Akatsuki backup**, including library entries that lived on the old server.
- **Chapter upload** to a self-hosted archive server.

## Staying up to date with Komikku

`.github/workflows/akatsuki-sync.yml` runs every 6 hours. When Komikku publishes a release, it replays the Akatsuki
commits onto that tag, then builds, signs and releases `v3.<Komikku versionCode>.N`. The in-app updater follows this
repository's releases. If the replay conflicts, nothing is released and an issue is opened with the steps to fix it.

The version is not Komikku's own: it has to sort above the Hyoukan-based releases (`v2.0.x.y`), both for Android and
for the in-app updater. The release notes name the Komikku base.

The app ID, name and version are set at build time by `app/akatsuki.gradle.kts`, so the fork never edits the
version lines upstream changes on every release.

### One-time GitHub setup

1. Make `main` the default branch: Settings → General → Default branch.
2. Add the repository secrets (Settings → Secrets and variables → Actions). Never paste their values in chat or in
   an issue.
   - `SIGNING_KEY`: your release keystore, base64-encoded (`base64 -w0 release.jks`). Use the same keystore as the
     Hyoukan-based releases, or the new app cannot install over the old one.
   - `ALIAS`, `KEY_STORE_PASSWORD`, `KEY_PASSWORD`: the keystore's alias and passwords.
   - `SYNC_TOKEN`: a fine-grained personal access token for this repository, with **Contents** and **Workflows**
     set to read and write.
   - `GOOGLE_CLIENT_SECRETS_JSON` (optional): base64 of the Google OAuth client JSON for Google Drive sync.
3. Under Actions, disable the upstream Komikku workflows. They need Komikku's own secrets:
   - CI (`build_push.yml`), Release Builder, Preview builders, Benchmark Builder
   - Codeberg mirror, Update website

## Rules for fork changes

- New code goes in `app/src/main/java/eu/kanade/tachiyomi/akatsuki/` (or `core/common/.../akatsuki/` for code the
  network layer needs).
- Edits to upstream files are kept small and marked, so rebases stay readable:
  - `// AK -->` … `// AK <--` around a block, or `// AK` at the end of a single line.
  - XML: `<!-- AK -->`.
- Strings go in `i18n-kmk/src/commonMain/moko-resources/base/strings.xml`, marked `<!-- AK -->`.
