# Getting started

## 1. Install the server

On a Linux machine that stays on (Ubuntu shown):

```bash
curl -fsSL https://raw.githubusercontent.com/Amateur-God/Akatsuki-Reader-Server/akatsuki/deploy/akatsuki-install.sh | sudo bash
```

It asks for a username and password; you'll need them in the app. Docker and other options are on the
[server wiki](https://github.com/Amateur-God/Akatsuki-Reader-Server/wiki/Install).

## 2. Install the app

Download it from the [latest release](https://github.com/Amateur-God/Akatsuki-Reader/releases/latest).
Most phones want `Akatsuki-nomtl-arm64-v8a-<version>.apk`. It installs alongside Hyoukan and other forks.

The app updates itself: it checks this repository's releases, and the update prompt shows what changed.

## 3. Connect

1. Open **Browse → Akatsuki Server → settings** (gear icon).
2. Enter the server address, for example `http://192.168.1.20:4567`, and your username and password.
3. Tap **Test connection**. It logs in and loads the server's sources.

## 4. Add extensions

Under **Server extensions**, tap **Load server extensions**, then install the ones you want. They are installed on the
server. Their sources appear in Browse, in the **Akatsuki Server** group, within a few seconds.

Add a manga to your library from one of those sources, and the server downloads all of its chapters.

## How the app and the server work together

For manga from server sources, the app's own features go through the server:

| In the app | On the server |
| :--- | :--- |
| Add to or remove from the library | The manga is added to or removed from the server library (removal: if that setting is on). |
| Categories | Copied to the server by name. |
| Reading, mark as read or unread | Copied to the server. Chapters read in the WebUI or on another device are marked read in the app within about ten minutes while it's open. |
| Library update | The server fetches each manga from the site and queues new chapters, per its auto-download setting. |
| Cloudflare | The server gets past it. The app shows its **Bypassing Cloudflare** banner while it does, and opens the server's check when a human is needed. The app's own Cloudflare popup and FlareSolverr settings don't apply. |
| Reading pages, covers | Served by the server, from its downloads when it has them. |
