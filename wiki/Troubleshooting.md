# Troubleshooting

## Test connection fails

- Open the server address in your phone's browser. If the WebUI doesn't load, the phone can't reach the server: check
  you're on the same network (or VPN), the address, and the port (4567 by default).
- Check the username and password.

## A server source shows an error in Browse

The message starts with what the server said. Common ones:
- **has blocked this server**: the site refuses the server's IP; see [[Moving your library]] for options.
- **Cloudflare check**: see [[Cloudflare checks]].

Other errors are often fixed by updating the extension under **Server extensions**.

## Chapters don't download

The server pauses a source that keeps failing or rate-limiting, so it doesn't hold up the others. See the server
wiki's [Downloads](https://github.com/Amateur-God/Akatsuki-Reader-Server/wiki/Downloads) page.

## Reporting a problem

Open an [issue](https://github.com/Amateur-God/Akatsuki-Reader/issues) with the app version (**More → About**), the
server version, and what you did. Crash logs: **More → Settings → Advanced → Dump crash logs**.
