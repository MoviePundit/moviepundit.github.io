# MoviePundit Stremio Addon

Extracts **directly playable `.m3u8` / `.mp4` / `.mpd` stream URLs** (with `behaviorHints.proxyHeaders`) for **native playback inside Stremio** only — no `externalUrl` browser fallback links.

Zero external npm dependencies (requires Node.js 18+).

## Install (via Netlify)

After merging PR #19 and deploying on Netlify:
- Landing page: `https://moviepundit.netlify.app/stremio/`
- Manifest URL: `https://moviepundit.netlify.app/stremio/manifest.json`

## Run Locally

```bash
cd stremio-addon
node server.js
```

Open `http://127.0.0.1:7000` and click **Install in Stremio**, or paste `http://127.0.0.1:7000/manifest.json` into Stremio's **Addons → Add Addon** bar.

## Optional Environment Variables

| Variable | Default | Purpose |
| :--- | :--- | :--- |
| `PORT` | `7000` | HTTP server port (standalone mode) |
| `TMDB_API_KEY` | built-in key | Converts Stremio IMDb IDs (`tt...`) to TMDB IDs |
| `STREAM_EXTRACTOR_URL` | *(unset)* | Optional HTTPS endpoint returning `{ streams: [{ url, quality, source, headers }] }` for custom/self-hosted extraction |

> **Note:** Because embed providers frequently block or obfuscate requests from cloud/datacenter IPs (including Netlify Functions), direct streams may return empty (`{ "streams": [] }`) unless a compatible `STREAM_EXTRACTOR_URL` is configured or the addon runs on a residential IP.
