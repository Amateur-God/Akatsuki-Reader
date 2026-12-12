# Moving your library to the server

After restoring a backup from another reader, your library points at extensions installed in the app. **Move library
to server** moves those entries onto the matching server sources:

1. It asks the server to install the extensions those entries need. A server source has the same ID as the app
   extension it comes from, so the match is exact.
2. It migrates each entry with the app's own migration. Read progress, history, categories, trackers, notes and
   custom covers come along.
3. The moved entries are added to the server's library, and the server starts downloading their chapters.

Progress is shown under the setting while it runs.

## When some entries don't move

The result says how many moved and, for the rest, why, grouped by cause. For example:

- **"has blocked this server"**: the site refuses the server's IP. Those entries can't move until it stops, or until
  the server uses another IP (see the server wiki's
  [Proxy and VPN](https://github.com/Amateur-God/Akatsuki-Reader-Server/wiki/Proxy-and-VPN) page).
- **"wants a Cloudflare check solved"**: solve the check (see [[Cloudflare checks]]), then run the move again.
- **"the server has no extension for them"**: add the extension repository that has them under **Server
  extensions**, then run the move again.

Running it again only retries the entries still left. Merged entries stay as they are: migrate the sources inside
them by hand from each entry's merge settings.
