# MoviePundit Android Phone

A lightweight, touch-friendly native **Android Phone** app for **MoviePundit**, featuring the same **3-layer Ad & Popup Blocker** and live multi-server streaming switcher as the TV app.

## Features

- **Ultra-Light Footprint** — Pure Kotlin + `AppCompat` + `RecyclerView` + built-in `RGB_565` LRU bitmap loader.
- **Touch-First UI** — Bottom navigation (`Home`, `Movies`, `TV`, `Saved`), hero spotlight banner, horizontal shelves, 3-column Search grid, and rotatable landscape fullscreen player.
- **Built-In 3-Layer Ad & Popup Blocker** (`AdBlocker.kt`) — Blocks 120+ ad/popunder/tracker domains, kills popups/redirects, and strips click-hijack overlays with a live `Shield: STRICT · N` toggle.
- **8 Verified Live Streaming Servers** — `VidLink`, `VidSrc SH`, `VidSrc TO`, `AutoEmbed`, `VidFast`, `2Embed`, `VidSrc CC`, and `MultiEmbed`.

## Building Locally

```bash
cd android-phone
gradle assembleDebug
# Output: app/build/outputs/apk/debug/app-debug.apk
```
