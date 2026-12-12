# Server settings

**Browse → Akatsuki Server → settings**

| Setting | What it does |
| :--- | :--- |
| Server address, Username, Password | How the app reaches your server. The password is stored encrypted. |
| Use the server's sources | Shows every source installed on the server in Browse. |
| Mirror library removals | Removing a manga from the app's library also removes it from the server's. |
| Test connection | Logs in and loads the server's sources. |
| Sync this library through the server | Sets up sync between your devices, hosted by the server (see below). |
| Server: download every chapter on library add | Adding a manga queues all of its chapters on the server. |
| Server: FlareSolverr | The server's FlareSolverr status, and its settings. |
| Move library to server | Moves library entries from app extensions to server sources: see [[Moving your library]]. |
| Server extensions | Install, update and remove extensions on the server. |

Settings that start with **Server:** are stored on the server, so they apply to the WebUI too.

## Sync between devices

**Sync this library through the server** keeps the library, categories, reading progress and history the same on
every device where you tap it. The server hosts the sync (it speaks SyncYomi's API), so there is nothing else to set
up. It fills in **Settings → Data and storage → Sync** for you; choose when to sync automatically there.

On a server with protocol v2 (Akatsuki Server .26 or later) the button also turns on **Use protocol v2**: the server
merges each change on its own, and a device sends and receives only what changed since its last sync. Tap the button
again on each device after updating the server to switch it over; the first sync after that sends the whole library.

Google Drive sync still works if you prefer it, but needs the app built with Google sign-in set up.
