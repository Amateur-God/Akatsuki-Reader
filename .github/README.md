<div align="center">

<img src="branding/banner.png" alt="Akatsuki Reader" width="100%"/>

# Akatsuki Reader

**A manga and novel reader for Android that keeps your extensions, library and downloads on your own server.**

[![Latest release](https://img.shields.io/github/v/release/Amateur-God/Akatsuki-Reader?label=Download&labelColor=09090B&color=FF1018)](https://github.com/Amateur-God/Akatsuki-Reader/releases/latest)
[![Build](https://img.shields.io/github/actions/workflow/status/Amateur-God/Akatsuki-Reader/akatsuki-sync.yml?branch=akatsuki&label=Build&labelColor=09090B&color=1A1A20)](https://github.com/Amateur-God/Akatsuki-Reader/actions/workflows/akatsuki-sync.yml)
[![License](https://img.shields.io/github/license/Amateur-God/Akatsuki-Reader?labelColor=09090B&color=1A1A20)](../LICENSE)

*Requires Android 8.0 or newer.*

</div>

---

## What it is

Akatsuki Reader is one half of a pair:

| | |
| :--- | :--- |
| **Akatsuki Reader** (this app) | The reader on your phone. Based on [Hyoukan](https://github.com/PineappleTwilight/hyoukan), so it keeps Hyoukan's novel reader, WebGPU reader, smart categories, trackers and the rest. |
| **[Akatsuki Reader Server](https://github.com/Amateur-God/Akatsuki-Reader-Server)** | Runs on your own machine. It holds the extensions, downloads every chapter of your library and gets past Cloudflare checks. It also serves the [web interface](https://github.com/Amateur-God/Akatsuki-Reader-WebUI). |

You install extensions once, on the server. The app shows every server source in Browse as if it were installed on
the phone.

## Features

- **Extensions on the server.** Popular, latest, search, filters and source settings all run on the server. Server
  sources have their own **Akatsuki Server** group in Browse.
- **Your library, downloaded for you.** Adding a manga adds it to the server library, and the server downloads every
  chapter. Removing it removes it from the server too, unless you turn that off.
- **Reading from your server.** Pages come from the server's downloaded copy. Download chapters in the app as usual
  to read offline.
- **Cloudflare checks, solved once.** The server runs its own FlareSolverr. When a site wants a human, the app opens
  the check in the server's own browser, so the clearance works for the server's downloads. If you're not in the
  app, you get a notification instead.
- **Move a restored library to the server.** Restore a backup in the app, then move it in one step: the server
  installs the extensions it needs, and read progress, categories, trackers and notes come along. If entries can't
  move, it tells you why.
- **Read progress and categories stay in sync** between the app and the server.
- **Follows Hyoukan.** Each new Hyoukan release is merged in automatically and released here, with a changelog.

## Get started

1. **Install the server** on a Linux machine (Ubuntu shown):
   ```bash
   curl -fsSL https://raw.githubusercontent.com/Amateur-God/Akatsuki-Reader-Server/akatsuki/deploy/akatsuki-install.sh | sudo bash
   ```
   Docker and other systems: see the [server's README](https://github.com/Amateur-God/Akatsuki-Reader-Server).
2. **Install the app** from the [latest release](https://github.com/Amateur-God/Akatsuki-Reader/releases/latest).
   Most phones want the `arm64-v8a` APK. It installs alongside Hyoukan and other forks.
3. In the app, open **Browse → Akatsuki Server → settings** (gear icon). Enter `http://<server-ip>:4567`, your
   username and password, then tap **Test connection**.
4. Add extensions under **Server extensions**. Their sources appear in Browse within a few seconds.

The [wiki](https://github.com/Amateur-God/Akatsuki-Reader/wiki) covers moving a library, Cloudflare checks and
troubleshooting.

## Documentation

- [Wiki](https://github.com/Amateur-God/Akatsuki-Reader/wiki): setup, everyday use and troubleshooting.
- [AKATSUKI.md](../AKATSUKI.md): how the fork is built, released and kept in step with Hyoukan.
- [Brand kit](branding/kit/README.md): logos, icons, banner, wallpapers and colours.

## Credits

Akatsuki Reader is built on [Hyoukan](https://github.com/PineappleTwilight/hyoukan), which is built on
[Komikku](https://github.com/komikku-app/komikku), [TachiyomiSY](https://github.com/jobobby04/TachiyomiSY) and
[Mihon](https://github.com/mihonapp/mihon). The server is a fork of
[Suwayomi-Server](https://github.com/Suwayomi/Suwayomi-Server). Thanks to everyone who works on them.

Akatsuki Reader has no extensions of its own and is not affiliated with any content provider.

## License

[Apache License 2.0](../LICENSE), like the projects it is based on.
