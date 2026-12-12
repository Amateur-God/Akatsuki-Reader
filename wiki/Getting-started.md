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
