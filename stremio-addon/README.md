# MoviePundit Stremio Addon

Combines:
- **Direct stream extraction (Option 3, best-effort):** Attempts to return directly playable `.m3u8` / `.mp4` / `.mpd` URLs (with `proxyHeaders`) and supports plugging in your own extractor via `STREAM_EXTRACTOR_URL`.
- **Fallback browser links (Option 2, guaranteed):** Always includes **MoviePundit Web Player** and each server (`VidLink`, `VidSrc SH`, `VidSrc TO`, `AutoEmbed`, `VidFast`, `2Embed`) via `externalUrl` so no movie or episode comes up empty.

Zero external npm dependencies (requires Node.js 18+).

## Run Locally

```bash
cd stremio-addon
node server.js
```

Open `http://127.0.0.1:7000` and click **Install in Stremio**, or paste:

```
http://127.0.0.1:7000/manifest.json
```

## Optional Environment Variables

| Variable | Default | Purpose |
| :--- | :--- | :--- |
| `PORT` | `7000` | HTTP server port |
| `TMDB_API_KEY` | built-in key | Converts Stremio IMDb IDs (`tt...`) to TMDB IDs |
| `WEB_PLAYER_URL` | `https://moviepundit.netlify.app` | Base URL for fallback `externalUrl` links |
| `STREAM_EXTRACTOR_URL` | *(unset)* | Optional HTTPS endpoint returning `{ streams: [{ url, quality, source, headers }] }` for custom/self-hosted extraction |

## Deploying for Remote Devices

Stremio requires **HTTPS** to install addons on phones/TVs. Deploy `stremio-addon/` to any Node host with HTTPS (e.g., **Render**, **Railway**, **Fly.io**, or a VPS with Caddy/Nginx):

- Build command: *(none needed — zero deps)*
- Start command: `node server.js`
- Install URL in Stremio: `https://<your-domain>/manifest.json`
