# MoviePundit

A fast, zero-build movie and TV streaming frontend powered by **TMDB** metadata and a multi-server embed player switcher. Deployed seamlessly on **Netlify** or **GitHub Pages**.

## Features

- **Multi-Server Embed Switcher** — Switch instantly between streaming providers with one-click fallback ("Next Server"):
  1. **VidLink** (`vidlink.pro`) — Primary server with custom theme & live `postMessage` watch progress tracking
  2. **VidSrc CC** (`vidsrc.cc/v2`) — Next-generation streaming API
  3. **VidSrc TO** (`vidsrc.to`) — Multi-source HD streaming API
  4. **VidSrc ME** (`vidsrc.me`) — Classic VidSrc API
  5. **VidSrc XYZ** (`vidsrc.xyz`) — Alternate VidSrc mirror
  6. **AutoEmbed** (`player.autoembed.cc`) — Auto-resolved streaming embeds
  7. **Embed.su** (`embed.su`) — Multi-host embed player
  8. **2Embed** (`www.2embed.cc`) — Wide-catalog movie & TV embeds
  9. **MultiEmbed** (`multiembed.mov`) — SuperEmbed aggregator fallback
- **Continue Watching & Watchlist** — Automatically tracks watched movies, last TV season/episode, and VidLink playback progress in `localStorage`.
- **Rich Browse & Discovery** — Hero spotlight, Trending Now, Popular Movies, Top Rated TV, genre filtering, sorting, pagination, and cast/trailer/similar title detail modals.
- **TV Episode Browser** — Season selector, previous/next episode controls, and visual episode cards with thumbnails and runtimes.
- **Live Search** — Debounced TMDB multi-search with keyboard shortcut (`/` or `Ctrl+K` / `Cmd+K`).
- **Runtime Settings** — Customize default server, edit provider base URLs if domains change, toggle servers on/off, or set your own TMDB API key directly from the UI (persisted in `localStorage`).
- **Zero-Build Static Architecture** — Pure HTML, CSS, and ES6+ JavaScript. No bundler or server required.

## File Structure

```text
├── index.html          # Semantic SPA shell, modals, and views
├── netlify.toml        # Netlify publish config, redirects, and headers
├── css/
│   └── styles.css      # Design system, layout, carousels, player, and responsive rules
├── js/
│   ├── config.js       # TMDB config, provider registry, and localStorage state helpers
│   ├── api.js          # TMDB v3 REST client with caching and helper formatters
│   ├── player.js       # Multi-server embed player, TV episodes, and VidLink progress sync
│   └── app.js          # Routing, views, hero, carousels, grids, search, details, settings
└── assets/             # MoviePundit brand assets
```

## Deploying on Netlify

1. Connect this repository in Netlify (or drag-and-drop the folder into Netlify Drop).
2. Leave **Build command** empty and set **Publish directory** to `.` (already configured in `netlify.toml`).
3. Deploy — no environment variables or build step required.

## Local Preview

```bash
python3 -m http.server 8080
# Open http://localhost:8080
```

## Disclaimer

MoviePundit does **not** host, store, or stream any video files directly. All metadata, posters, and trailers are fetched from [TMDB](https://www.themoviedb.org/). Playback is provided via third-party external embed services whose availability and ads are controlled by those respective providers.
