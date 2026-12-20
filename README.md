# Helperz TV

**Helperz TV** is a free, open-source Android IPTV player by **Techhelperz** —
a full-featured OTT Navigator-style player built from scratch with AndroidX
Media3 (ExoPlayer). It is an original app and is not affiliated with
OTT Navigator.

📣 **Telegram channel:** https://t.me/techmalayalamz
▶️ **YouTube:** @TECHHELPERZ · **Instagram:** @tech_helperz

> **Player only.** Helperz TV does not provide, host or sell any TV channels,
> movies or subscriptions, and no paid content is included. The built-in
> "Helperz Free Channels" list contains only free, official public streams.
> You add your own providers and must have the right to watch that content.

## Features

- 📺 **Live TV / Movies / Series** sections with categories and search
- ➕ **Providers** — add many, switch/edit/refresh/remove:
  - M3U/M3U8 playlist **link**
  - M3U **file** from your device (copied into the app)
  - **Xtream Codes** (server + username + password)
  - **Stalker / Ministra portal** (portal URL + MAC address)
  - Per-provider: EPG URL, EPG time shift, custom User-Agent, auto-update
    interval
- ✅ **Helperz Free Channels** preloaded (free official streams, updated online)
- 🗓️ **Full EPG guide** — channels × programmes, day navigation (−7…+7 days),
  programme details, **watch reminders**, now/next on channel cards
- ⏪ **Catch-up / archive** from past EPG programmes where your provider
  supports it (Xtream timeshift, M3U catchup attributes)
- 🔒 **Parental control** — PIN (stored hashed), adult categories auto-lock,
  lock/hide any channel or category (long-press)
- ▦ **Multi-screen** — watch 2–4 channels at once, tap for audio focus,
  change/swap/close per tile
- ⏺️ **Recording** — record live channels to `Movies/HelperzTV`
  (HLS segments and direct streams saved as `.ts`; DRM streams cannot be
  recorded), recordings list with play/delete
- ★ **Favorites with groups** + section filters, **Continue watching** row
  with progress, recently watched, mark watched
- 🎬 **Movie details** before play (plot, rating, year, genre, duration, cast
  from Xtream info)
- 🔢 **Channel-number zap** (type the number on live TV), sort provider/A–Z,
  grid/list view, channel logos and posters
- ⚙️ **Settings** — theme (system/dark/light), start section, autoplay last
  channel, buffer size, decoder preference (auto/hardware/software),
  background play with media notification, playlist/EPG auto-refresh,
  global User-Agent, clear cache
- 💾 **Backup / restore** providers + favorites + settings + PIN/locks as JSON
  (the backup contains your provider passwords — keep the file private)
- 📱🖥️ **Android phone, tablet, TV, TV box, Android TV stick and
  Fire TV** — one APK, see Device support below

## Device support

One APK installs and runs on all of these (Android 8.0+):

- 📱 **Android phone / tablet** — touch gestures, PiP, rotation button,
  background play with notification
- 📺 **TV, Android TV and Fire TV** — leanback launcher + TV banner,
  landscape, overscan-safe layout, big focus highlights
- 📦 **TV box** (including generic boxes without leanback/touchscreen)
  and **Android TV stick / Fire TV stick** — installs without
  touchscreen/telephony/camera/GPS/NFC/Wi-Fi hardware, ethernet boxes
  included; low-RAM devices get capped multi-screen (2) and buffers

**Remote control (D-pad) everywhere:** clear teal/white focus ring on
every button, card, chip and row; MENU key = long-press options
(favorite/lock/hide/delete/change channel); player keys — OK shows
controls, Left/Right seek (VOD) or zap (Live), Up/Down and Channel +/−
zap, number keys type a channel, MENU opens More, GUIDE opens the EPG
guide, media play/pause/ff/rw work, BACK hides controls before exiting.

### Video player (MX Player-style)

- 🔍 **Pinch-to-zoom** video 1x–4x, drag to pan while zoomed,
  double-tap to reset zoom
- ⟳ **Rotation button** — portrait ↔ landscape, works even when system
  auto-rotate is off
- 👆 **Gestures** — swipe to seek (movies/series) or zap channels (live),
  swipe right side for volume, left side for brightness,
  double-tap ±10s (or prev/next channel on live)
- 📐 **Aspect ratio**: Fit / Fill / Zoom / Stretch / 16:9 / 4:3
- ⏩ **Playback speed** 0.25x–3.0x, 🎧 audio tracks, 💬 subtitle tracks
  (+ external `.srt` / `.vtt` / `.ass` subtitles)
- 🔒 Controls lock (phone), 🖼️ picture-in-picture (phone/tablet),
  background play with notification (phone), sleep timer,
  external-player chooser, record from the player
- ↩️ **Resume playback** for movies and episodes
- 🔁 Live auto-reconnect with retry if a stream drops

## Build

Requirements: JDK 17 and Gradle 8.9 (or Android Studio).

```bash
gradle assembleDebug
```

The APK is created at `app/build/outputs/apk/debug/app-debug.apk`.
Every push to `main` also builds the APK automatically with GitHub Actions,
and pushing a tag like `v1.0.0` publishes a GitHub Release with the APK attached.

## Tech

- Kotlin, AndroidX, Material 3
- AndroidX Media3 ExoPlayer (HLS + DASH)
- Minimum Android: 8.0 (API 26)

## License

MIT — see [LICENSE](LICENSE). AndroidX Media3 is licensed under Apache License 2.0.
