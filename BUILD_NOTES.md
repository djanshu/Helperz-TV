# Helperz TV v1.0.0 — Build notes (20 Dec 2026)

Brand-new **separate** app at `~/workspace/helperz-tv/`, built at
Techhelperz's request ("ott navigator appinte oru clone undakanam ella
optionsum vennam", then corrected: "Vere app mathi th player venda" —
a separate app, not TH Player). Name "Helperz TV" confirmed by him
("Name ok ann"). Package `com.techhelperz.helperztv`, versionCode 1,
versionName 1.0.0.

**TH Player and TH Vision were not touched.** TH Vision v1 code was
copied as the technical base and rebranded (package, name, strings,
teal/purple colors, default playlist name); everything below was added
in this project only.

**Not published anywhere** — no GitHub repo, no Telegram post, no bot
indexing. Publishing needs his go-ahead.

## Toolchain (same proven setup, no new dependencies)

AGP 8.7.3, Kotlin 2.0.21, Gradle 8.9 (Actions), compile/target SDK 35,
min SDK 26, Media3 1.4.1 (ExoPlayer + HLS + DASH + UI), AppCompat 1.7.0,
Material 1.12.0, RecyclerView 1.3.2. GitHub Actions workflow included
(`Helperz-TV.apk` artifact, tag releases), not pushed.

## Implemented (all options)

1. **Providers**: M3U link, M3U local file (picker, copied into app
   storage, replaceable), Xtream Codes, Stalker/Ministra portal
   (portal URL + MAC; handshake/get_profile/get_genres/get_all_channels,
   VOD + series best-effort, token caching, create_link resolution with
   ffmpeg/auto prefix stripping, MAG user-agent + cookie headers).
   Edit/refresh/remove, per-provider + global User-Agent, per-provider
   EPG URL, EPG time shift, auto-update interval (provider or global).
2. **EPG**: full guide screen (channel × programme, day navigation
   −7…+7, search, programme details), watch reminders (inexact alarm +
   notification, no exact-alarm permission), catch-up from past
   programmes (Xtream `/timeshift/…` URL; M3U catchup-source template,
   append and Flussonic/shift conventions; hidden when unsupported).
   XMLTV window widened to ±7 days with descriptions, hard caps kept.
3. **Parental control**: PIN set/change/remove (salted SHA-256, never
   plain), adult keyword categories/channels auto-lock when a PIN is
   set, manual lock/hide per channel and per category (long-press),
   PIN prompt for locked content, settings and unhide/unlock.
4. **Multi-screen**: 2–4 tiles, tap for audio focus, per-tile channel
   picker, close, swap, add screen.
5. **Recording**: real recorder — HLS (master→best variant, segment
   polling/append) and direct TS/MP4 stream copy, saved to
   `Movies/HelperzTV` via MediaStore (app folder on API 26–28),
   recordings list with play/delete. DRM/`EXT-X-KEY` streams are
   detected and refused honestly; DASH not recordable; fMP4/CMAF HLS
   saved as concatenated `.ts` may not play everywhere.
6. **Player/settings options**: buffer presets (Default/Low/High via
   LoadControl), decoder preference (Auto/Hardware/Software via codec
   selector reordering with fallback), external-player chooser,
   channel-number zap (typed digits + dialog), sort provider/A–Z,
   favorites groups + section filters, continue-watching row with
   progress, VOD details (Xtream get_vod_info) before play, mark
   watched. MX-style player kept whole: pinch zoom 1x–4x + pan,
   rotation button, swipe seek/zap/volume/brightness, aspect modes,
   speed, audio/subtitle tracks + external subs, lock, PiP, sleep
   timer, resume, live auto-reconnect, `.ts` fallback.
7. **General settings screen**: theme system/dark/light, start section,
   autoplay last channel, playlist/EPG auto-refresh interval, clear
   cache, backup/restore expanded (settings, PIN hash, locked/hidden,
   watched, favorite groups; UI warns backup contains passwords),
   About with Telegram/YouTube/Instagram links.
8. **Background play**: foreground service (`mediaPlayback` type) +
   media notification with play/pause/stop while background play is on.

Default playlist is only his legal free helperzplaylist
("Helperz Free Channels"). Player-only; no pirated/paid streams,
no OTT Navigator code/assets/name/logo, nothing premium/cracked.

## Verified locally (static only)

- All XML well-formed (manifest, layouts, values, drawables).
- `R.id/R.layout/R.drawable/R.string/R.style/R.mipmap` cross-checked
  against `res/`; manifest declares every activity/service/receiver
  used (Main, Player, Settings, EpgGuide, MultiScreen, Recordings,
  PlaybackService, ReminderReceiver) plus permissions
  (INTERNET, WAKE_LOCK, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_MEDIA_PLAYBACK, POST_NOTIFICATIONS).
- Brace/paren balance checked with a Kotlin-aware lexer
  (Parsers' raw-string regex is a known false positive; it is the
  same line that compiled in TH Vision).
- New identifiers grepped across files (Stalker, Parental,
  PlayerFactory, Recorder, PlaybackService, catchup/resolve paths).
- No TODO/fake buttons; every menu item has a real code path.

## NOT verified (important)

- **No local compile was possible**: this machine has no JDK, Gradle
  or Android SDK. Compile verification awaits the first GitHub Actions
  run after his go-ahead to push. Do not claim the APK builds until then.
- Stalker, Xtream catch-up/VOD-info and XMLTV parsing follow the
  standard protocol shapes but were not tested against a live portal/
  server/feed in this session. Stalker endpoint discovery tries
  `portal.php`, `server/load.php`, `stalker_portal/server/load.php`.
- Android TV / Fire TV, multi-screen, recording and background-service
  behaviour not tested on a device/emulator.
- YouTube link in About is `https://www.youtube.com/@TECHHELPERZ`
  (from his channel name) — verify it opens his channel before publish.
- Light theme: main screen + settings adapt; channel cards stay dark
  (OTT-style) in both themes.

## Known limitations

- Recording: one at a time; process kill stops it; no DASH/DRM.
- Reminders use inexact alarms (may fire slightly late under Doze).
- Multi-screen rebuilds players on tile changes (brief rebuffer);
  channel picker list is capped (no search inside picker).
- EPG guide renders first 300 matching channels.
- Playlists capped at 30,000 entries; channel cache is JSON in the
  app cache dir.
- Debug-signed APK (Play Protect warning) until release signing /
  Play Store is decided.

## Exact next steps (only on his go-ahead)

1. He approves pushing to GitHub (new repo, e.g. `djanshu/Helperz-TV`).
2. Push project; if the workflow file push returns 403 via the GitHub
   integration (as with TH Player), add `.github/workflows/build.yml`
   through the GitHub web editor signed in as @djanshu.
3. Confirm Actions green, download `Helperz-TV.apk`, fix compile
   errors if any and re-push.
4. Test on his phone: free channels, add M3U link/file + Xtream +
   Stalker, EPG guide/catch-up/reminder, PIN lock, multi-screen,
   recording, background notification, backup/restore.
5. Send APK to him personally first; channel post + bot indexing only
   after his test verdict and approved caption.

## TV / TV-box / stick audit (21 Dec 2026)

He added: "ee app tv tvbox android phone android tv stick ennivayil
okey support cheyanam" — must support TV, TV box, Android phone and
Android TV stick, all of them. Audited every screen and fixed locally
(source was already pushed to djanshu/Helperz-TV main `bd2dd27`;
these fixes are local, not yet pushed, workflow/APK still pending).

New `TvSupport.kt` centralises device detection (leanback feature,
television UI mode, or generic box = no touchscreen + large screen),
landscape lock on TV, overscan padding, focus-ring backgrounds,
focus scale, MENU-key long-press alternative, low-RAM detection,
PiP/notification guards. Phone touch behaviour is unchanged.

Gaps found and fixed:

1. **Manifest/installability**: only leanback+touchscreen were
   optional. Added `required=false` for faketouch, telephony, camera
   (+autofocus), location (+GPS), NFC, microphone, bluetooth,
   gamepad, Wi-Fi (ethernet boxes) and picture-in-picture, so no TV
   box/stick is blocked from installing. LAUNCHER +
   LEANBACK_LAUNCHER + banner kept; `resizeableActivity` on the
   application; `density|fontScale` added to configChanges so TV
   display-size changes don't restart playback; Main
   `windowSoftInputMode=adjustResize` for the TV keyboard.
2. **Remote navigation**: EPG programme chips, multi-screen tiles and
   recording rows were clickable but **not focusable** — unreachable
   by remote. All are now focusable with teal/white focus rings and
   focus scale. Programmatic buttons/rows (Settings, EPG,
   multi-screen, recordings) had flat backgrounds with no focus
   state; all now use state-list focus backgrounds. Scroll
   containers/RecyclerViews no longer swallow D-pad focus
   (`descendantFocusability=afterDescendants`, focusable=false).
   Sensible initial focus on TV per screen (selected tab, first EPG
   chip, first tile, first recording/Back, Theme row, Play/Pause).
   Focus is restored after Settings rebuilds, multi-screen rebuilds,
   recordings refresh/delete, and Main list refresh/filter;
   `setupEntryList()` no longer recreates the adapter on every
   resume (focus/scroll loss returning from the player). Long-press
   actions (favorite/lock/hide category, delete recording, change
   multi-screen channel) also work via MENU/INFO key. BACK clears an
   active search on Main before exiting; MENU outside cards opens
   Providers. Dialog forms focus their first field; PIN dialog
   submits on TV-keyboard Done; search keyboard action jumps focus
   into results.
3. **Player remote keys**: previously only channel/page/media-next/
   prev and digits. Now full handling in `dispatchKeyEvent`: OK/Enter
   shows controls when hidden (focus on Play/Pause), Left/Right seek
   ∓10s (VOD) or zap (Live) while hidden and move button focus while
   shown, Up/Down zap on Live, Channel/Page/media-next/prev zap,
   media play/pause/stop/ff(+30s)/rw(−30s), digits incl. numpad zap,
   MENU/SETTINGS = More, GUIDE/INFO/TV = EPG guide, BACK = unlock →
   hide controls → exit. Controls now auto-hide after 6s while
   playing (they previously stayed on screen forever on TV), any
   button focus/click postpones it, error box cancels it and focuses
   Retry. Zap shows the control bar so channel name/EPG is visible.
4. **TV layout**: landscape locked on TV/box/stick for every screen
   (phone rotation unchanged); overscan-safe padding (40dp sides) on
   TV roots and player control bars; grid columns from real width
   (TV 5–7, phone 2–3); bigger text on TV in Settings/EPG/
   multi-screen/recordings; Rotate/Lock/PiP buttons hidden on TV,
   PiP guarded by the actual PiP system feature;
   POST_NOTIFICATIONS is never requested on TV and the background-
   play foreground service/notification is phone-only (TV pauses on
   leave). Reminder alarms still set on TV but the notification may
   not surface there — known limitation.
5. **Low-end box/stick performance**: multi-screen capped at 2 on
   low-RAM devices (4 otherwise, with an explanatory toast); High
   buffer preset capped at 24 MB target buffer on low-RAM; image
   cache sized to heap (4–16 MB) and logo downloads bounded to 2 MB
   with downsampling; search filtering debounced 250 ms;
   recordings MediaStore query moved off the main thread.

Still **not verified**: no local compile (no JDK/Gradle/Android SDK),
no APK yet, and **not tested on real TV / TV-box / stick hardware** —
remote behaviour, leanback launcher appearance, overscan and
low-RAM caps are implemented to Android TV guidance and statically
checked only. First real test must be: install on his TV/box/stick,
launch from the TV home row, D-pad through every screen, play/zap/
seek with the remote, add a provider with the on-screen keyboard.
