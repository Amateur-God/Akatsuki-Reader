# Cloudflare checks

The server's FlareSolverr passes most Cloudflare checks by itself. When it can't, a human has to solve the check once,
and the server's downloads from that site wait until then.

- **While you're using the app**, the check opens on its own. It shows the site in the server's own browser, so the
  clearance is valid for the server.
- **Otherwise** you get a notification: tap it to open the check.

Solve the check as you would in a browser. The screen closes by itself once the server has the clearance, and the
server retries the downloads that failed.

If you close the screen without solving it, the app won't open it again for that site for 30 minutes. The
notification and the WebUI banner still work in the meantime.

The WebUI shows the same check as a banner, with a **Solve** button.

While FlareSolverr on the server is getting past a site for something you opened, the app shows **Bypassing
Cloudflare via FlareSolverr** with the site's name (if **Settings → Advanced → Network → Cloudflare bypass banner** is
on). The app's Cloudflare popup setting doesn't affect server checks: they always open.

## "has blocked this server"

Cloudflare refused the server's IP outright. There is nothing to solve. See the server wiki's
[Cloudflare checks](https://github.com/Amateur-God/Akatsuki-Reader-Server/wiki/Cloudflare-checks) page.
