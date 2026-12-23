# MoviePundit Android TV

A lightweight, D-pad remote-friendly native **Android TV** app for **MoviePundit**, featuring a built-in **3-layer Ad & Popup Blocker** and a multi-server streaming switcher.

## Highlights

- **Ultra-Light Footprint** — Pure Kotlin + `AppCompat` + `RecyclerView` with a built-in `RGB_565` LRU bitmap loader (zero Compose/Glide/Retrofit bloat). Fast even on low-RAM Android TV sticks (Fire TV Stick, Mi Box, Chromecast with Google TV).
- **Remote-Friendly (D-pad) UI** — Clear focus rings, scale animations, landscape Leanback-style rows, TV banner, and hardware `MENU`/`INFO`/`BACK`/`DPAD` handling.
- **Built-In 3-Layer Ad & Popup Blocker** (`AdBlocker.kt`):
  1. **Network Blocking** (`shouldInterceptRequest`) — Blocks 120+ ad, popunder, redirect, tracker, and crypto-miner domains plus suspicious ad URL patterns (returning empty HTTP 204).
  2. **Popup & Redirect Firewall** — Rejects every `onCreateWindow` popup/tab and blocks non-HTTP schemes (`intent://`, `market://`) and cross-domain spam hijack redirects.
  3. **Injected JS Ad-Shield** — Disables `window.open`, silences dialogs/notification prompts, hides floating ad tags, and removes invisible full-screen click-hijack overlays.
  - Toggle between **STRICT**, **STANDARD**, and **OFF** live from the player HUD, with a live blocked-ad counter!
- **Virtual TV Air-Mouse Cursor** — Press **Cursor** in the player HUD to move a pointer with D-pad arrows and click embedded player buttons (Play, Quality, Subtitles, Fullscreen) with `OK`.
- **9 Streaming Servers** — `VidLink`, `VidSrc CC`, `VidSrc TO`, `VidSrc ME`, `VidSrc XYZ`, `AutoEmbed`, `Embed.su`, `2Embed`, `MultiEmbed` with one-click **Next Server →** fallback.
- **Continue Watching & Watchlist** — Local persistence via `SharedPreferences`, including VidLink `postMessage` progress tracking and TV season/episode recall.

## Building the APK

```bash
cd android-tv
gradle assembleDebug
# Output: app/build/outputs/apk/debug/app-debug.apk
```

For a minified release build:

```bash
gradle assembleRelease
```

## Installing on Android TV / Fire TV

```bash
adb connect <TV_IP>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
