<p align="center">
  <a href="https://mcglothi.github.io/couchgoblin/"><img src="docs/brand/banner.jpg" alt="CouchGoblin: Plex, Jellyfin and Emby from the couch" width="100%"></a>
</p>

<p align="center">
  <a href="https://mcglothi.github.io/couchgoblin/"><b>Website</b></a> ·
  <a href="#whats-different-from-plezy">What's different</a> ·
  <a href="#install-a-local-android-build">Install</a> ·
  <a href="#build-and-test">Build</a> ·
  <a href="#remote-control-api">Remote API</a>
</p>

<p align="center">
  <img alt="Android TV" src="https://img.shields.io/badge/Android%20TV-Shield-f2b544?style=flat-square&labelColor=14171d">
  <img alt="Plex · Jellyfin · Emby" src="https://img.shields.io/badge/Plex%20%C2%B7%20Jellyfin%20%C2%B7%20Emby-client-f2994a?style=flat-square&labelColor=14171d">
  <img alt="Kotlin Multiplatform" src="https://img.shields.io/badge/Kotlin-Multiplatform-b18cff?style=flat-square&labelColor=14171d">
  <img alt="License GPL-3.0" src="https://img.shields.io/badge/license-GPL--3.0-7bd88f?style=flat-square&labelColor=14171d">
</p>

CouchGoblin is a Kotlin Multiplatform client for Plex, Jellyfin and Emby, with a remote-first Compose interface for Android TV and NVIDIA Shield. It also runs on Android phones and desktop; the repository retains upstream's native Apple targets.

CouchGoblin is a fork of Plezy by edde746 (https://github.com/edde746/plezy).

This is a modified development version. There is no CouchGoblin public release channel yet. Upstream Plezy downloads are not CouchGoblin builds. Upstream update feeds and service registrations remain inherited; the in-app updater is not a CouchGoblin release channel. Bring your own media server; the app supplies no media.

## Screenshots

Captured from the TV layout (960×540 dp, the NVIDIA Shield's 1080p at 2×) by the Compose test harness, so they show the
real screens without anyone's media library. Photos from a living-room Shield will follow.

| Settings: section list and Appearance | Sizes, each with a live preview |
| --- | --- |
| ![Settings on TV](docs/screenshots/settings-appearance.png) | ![Sizes](docs/screenshots/settings-sizes.png) |
| **Subtitle Styling with a live frame** | **Theme gallery (Base16)** |
| ![Subtitle styling](docs/screenshots/settings-subtitles.png) | ![Themes](docs/screenshots/settings-themes.png) |

Every visual setting shows a miniature of the screen it changes, redrawn as the slider moves:

![Setting previews](docs/screenshots/previews-sheet.png)

Subtitle size, position, background and colour preview before they are saved:

![Subtitle previews](docs/screenshots/subtitle-previews.png)

## What's different from Plezy

CouchGoblin starts from Plezy 3.0.0-beta.5 (the Kotlin Multiplatform rewrite) and is tuned for one job: a Plex couch
setup driven by a TV remote, with requests and downloads managed from the same app. Everything upstream does still
works; the list below is what this fork adds or changes.

### Look and feel

- **New default look.** The Plezy Amber theme, a raised TV focus (lifted fill, accent ring and soft halo) and
  optional background patterns and corner glows. Reduced-effects devices keep the pattern (it is one cached tile) and
  drop everything costly.
- **Base16 theme gallery.** Hundreds of community palettes, searchable and filterable, each previewed live behind the
  gallery before it is applied, with the accent picked from the palette's own colour swatches.
- **Sizes, all in one place.** Card size per surface (Home, Library, Explore; posters and landscape separately),
  library density as a percentage, grid gap, details-panel height, show-title size and five text scales. Each has a
  live miniature preview.
- **Home details panel.** The focused show's logo or title, episode caption, badges and at least one line of
  description, sized by the user from the smallest panel that keeps the description to the largest that keeps one row.

### Settings

- **Task-based sections** (Appearance, Home & Sidebar, Playback, Video & Display, Audio & Subtitles, Libraries &
  Live TV, Connections, Requests & Discovery, Remote, Voice & Cast…) instead of one long list, with Basic and Advanced
  visibility.
- **An inspector for every setting.** What it does, what it is set to, its default, and, when it can't take effect
  yet, why and a link to what it needs ("Needs Seerr", "Turn on Explore first"). Sections that need setup say so.
- **Search that finds symptoms**: "judder", "stutter", "dialogue", "captions" land on the settings that fix them.
- **Server Health**: each server's address, whether it is local, relay or remote, and measured latency.
- **Subtitle Styling** with a live 16:9 frame, sliders in plain words (Bottom, Raised, Off, 100%) and every system font
  listed in its own face.

### Backup & Sync

Settings → Backup & Sync keeps copies of this device's settings and restores them, with or without a Git repository.

- **Where backups go.** This device (inside the app; the last 10 are kept), a network share (SMB2/3, Android and
  desktop), a WebDAV folder (Nextcloud, a NAS), or a private GitHub/Forgejo repository for sync between devices. A
  shared folder can hold several devices' backups; each device prunes only its own. Another CouchGoblin on the network
  can be a restore source: its settings come through its remote-control API (the address and token under Remote
  Control → Connection on that device), settings only.
- **Guided setup.** Each place takes two or three short steps with a help line under every field; rarely needed fields
  (SMB domain and folder, Git branch and path) are folded under Advanced. Saving tests the connection.
- **Automatic backups**: off, daily, or shortly after settings change.
- **Restore with a preview.** Pick a backup by date and device, see what will change in plain words, then apply.
  Sizes and text scales from a different kind of device (a phone backup on a TV) are left out.
- **Sign-ins only if you ask, and only encrypted.** By default a backup holds settings only. "Include sign-ins and API
  keys" adds your servers, profiles and Sonarr/Radarr/Seerr/download-client connections, encrypted with a passphrase
  you choose (PBKDF2-SHA256, 600,000 rounds, AES-256-GCM) and never stored, so a new device can restore everything.
  The PIN Lock PIN and profile PINs are never included; automatic and Git backups never carry sign-ins.

### PIN Lock

- **Optional, and off by default.** Until it is turned on there is no lock icon or PIN prompt, and everyone has full
  access.
- **One profile, chosen protections.** The sidebar or rail lock/unlock icon hides or reveals protected libraries and
  admin tools. Settings → PIN Lock has the master switch, set or change PIN, protected libraries and feature gates;
  suggested gate choices apply when it turns on, and library checkboxes are mirrored in Manage libraries.
- **Relocks when you need it to.** It always relocks when the app backgrounds, and can also relock after a chosen idle
  time. PIN Lock settings remain PIN-protected while the lock is on.
- **A device-side convenience lock.** It does not replace Plex managed-user library restrictions, which remain the
  server-side enforcement.

### Requests, Sonarr and Radarr

<img align="right" width="190" src="docs/brand/mascot-remote.png" alt="">


- **Seerr built in.** Request movies and series (seasons, 4K) from search, Explore and details; a Ready to Watch shelf
  for requests that have arrived; admin approve/decline.
- **Browse by streaming service.** Rows for Netflix, Prime Video, Disney+, Max, Hulu, Apple TV+ and more (via Seerr's
  watch-provider discovery), each title requestable in place.
- **Media Manager.** Direct Sonarr and Radarr connections with the download queue, progress and a release calendar;
  their addresses and keys can be imported from Seerr in one step.

### New in this build

- **Smart Home rows:** "Because you watched", top-rated unwatched, more from an actor or director you just
  watched, and collections you started; fetched after the server's own rows so Home stays fast.
- **Silent trailer previews** behind the focused title on Home (opt-in, muted, off in reduced-effects mode).
- **Downloads in Media Manager:** SABnzbd and Transmission speed, ETA and pause/resume; **Tautulli** "Now
  streaming" (who, what, direct play or transcode and why) in Server Health.
- **Night mode** audio (dialogue-friendly compression) and a **downmix style** choice including a Pro Logic II
  matrix for receivers and soundbars.
- **Ambient screensaver** of your library's backdrops, in the app and as an Android TV screen saver.
- **One card per title** when the same movie or episode exists more than once, with a version picker on play.
- **Quick filter chips** above TV library grids, and original-language titles under the title.
- Update checks read CouchGoblin's own releases.

### Navigation and remote

- **Sidebar library shortcuts** per device, collections as their own library section, more sort options, and filter
  sheets with explicit Apply/Cancel.
- **Focus that stays put.** Entering a library lands on its cards; Back returns to where you were, not to the top.
- **Remote-control HTTP API and MCP bridge** for playback, content, lock, sync, connections, media management, navigation and diagnostics, paired by QR code, plus
  play-by-name voice links that resume the copy you were watching.

### Under the hood

- Separate Android application ID (`net.timmcg.couchgoblin`, `.dev` for test builds) and its own `goblin://` scheme
  (`plezy://` still accepted), per upstream's trademark policy.
- Hundreds of added unit and Compose UI tests; the TV screens above are rendered by those tests.

## Features

The fork adds and develops:

- Seerr movie and TV requests from search, with season/4K selection and a confirmation summary. Recent searches are saved per profile; server failures stay visible with Retry.
- A Ready to Watch shelf for requests that have arrived, with request progress and admin approval/decline controls.
- A local remote-control HTTP API and an MCP bridge for playback, content, lock, sync, connections, media management, navigation and diagnostics, with QR pairing from the Connection row.
- Per-device library shortcuts in the TV sidebar, collections in their own library section, additional sort options, and filter sheets with explicit Apply/Cancel.
- An offline Base16 theme gallery, accent selection and optional background patterns/corner glows. **Plezy Amber** (`plezy-amber`) is the default theme.
- Task-based settings sections, Basic/Advanced visibility (Advanced by default), and a focused-setting inspector.
- Bedroom Shield defaults: focused Home information, medium Home cards, compact libraries, larger sidebar/description text, top-aligned library shortcuts, and episode details on selection.
- Direct Sonarr/Radarr connections with queue progress and release calendars.
- TV focus with a raised fill, accent ring and soft halo. Reduced effects disable expensive decoration; no blur or per-card shadows are needed.
- Voice/play-by-name links and remote requests that resume the copy you were watching.
- Optional PIN Lock: choose protected libraries and feature gates for one profile, with background/idle relock; Plex managed-user library restrictions remain server-side enforcement.

The upstream foundation includes multi-server browsing, video and music playback, subtitles, audio tracks, downloads, profiles, live TV, watch history integrations and Watch Together. Availability depends on the server and platform. Seerr movie/TV parity and a direct Sonarr/Radarr admin area remain active development work.

## Install a local Android build

<img align="right" width="170" src="docs/brand/mascot-popcorn.png" alt="">


Build the harness APK below, then copy it to your own Android device using your preferred installation method. No device connection is needed to build it.

- Release launcher name: **CouchGoblin**.
- Debug/harness launcher name: **CouchGoblin Dev**.
- Android application IDs: `net.timmcg.couchgoblin` (release) and `net.timmcg.couchgoblin.dev` (debug/harness).
- CouchGoblin installs as a separate app with a fresh database. No migration from the old Plezy package is performed.
- Kotlin source packages and namespace remain `com.edde746.plezy`.

Keep development APKs separate from production playback setups until tested on the target hardware.

## Build and test

The Gradle wrapper is included. On macOS, install JDK 27 and the Android SDK, then:

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME="$(/usr/libexec/java_home -v 27)"
./gradlew -q :ui-compose:compileKotlinJvm :app-desktop:compileKotlin
./gradlew -q :shared:jvmTest :ui-compose:jvmTest :dev:jvmTest
./gradlew -q :app-android:assembleHarness
```

Find the APK under `android/app/build/outputs/apk/harness/`. Gradle can resolve the additional Java toolchains required by desktop modules. A desktop runtime needs the platform's native mpv dependencies; packaging helpers and dependency checks live in `desktop/app/packaging/`.

```sh
./gradlew :app-desktop:run
./gradlew :app-desktop:createReleaseDistributable
```

Desktop distributables use the display name CouchGoblin. Existing internal storage paths, package identifiers and script filenames retain `plezy` for compatibility. Apple builds use `apple/project.yml` (XcodeGen) and the retained native targets; they are not validated by the JVM/Android commands above.

### Build identity

`gradle.properties` is the single source of CouchGoblin's release version (`couchgoblin.version`, initially `0.1.0`). Android derives its version code from that semantic version with a `10_000_000` floor, safely above every historical Plezy channel/ABI code; the existing Amazon and ABI offsets are then applied. Builds embed the short Git commit (`unknown` outside a Git checkout) and UTC build date, and show them in About, logs, exports, and `/status`.

## Remote-control API

Enable **Settings → Remote, Voice & Casting → Remote Control**, then turn on **Web configuration** and select **Connection**. The web toggle is off by default, depends on Remote Control, and makes `GET /` and `GET /ui` return 404 while off; it never disables the API. The screen shows the LAN URL and a QR code for `http://<device-host>:<port>/#t=<token>`; the fragment keeps the token out of HTTP requests and server logs, and the page saves it only in that browser's local storage. **Control port** defaults to **48650** and accepts 1024–65535. Changing it restarts the API/web listener; an occupied port is reported on the Remote Control screen and the previous port is kept. The port is exported with device settings but is not Settings Sync data, so another device cannot silently change it.

The web page's **Devices** view lists paired browser devices and LAN peers exposed by CouchGoblin discovery. Scan each device's QR (or paste its address and token) to pair it; tokens are stored separately per host:port. You can apply connection saves or setting changes to all paired devices and compare the first two paired devices' differing settings. Cross-device browser calls use CORS only for `http://<private-RFC1918-IPv4>:<port>` origins (10/8, 172.16/12, or 192.168/16); preflight is answered, wildcard origins are never used, and bearer authentication still applies. **Forget this device** removes this browser's saved token. **Revoke paired remotes** replaces the token. Each API request needs `Authorization: Bearer <token>`.

All arguments are JSON bodies: the server drops query strings, so reads with arguments are `POST`. Errors are `{"error":"…"}`. A lock denial is HTTP 403 with `{"error":"Locked: unlock CouchGoblin first","gate":"<gate>"}`; it never opens a TV PIN prompt. PINs, tokens, API keys, passwords and PIN hashes are write-only: the API never returns or logs them. Mutations return their new state. A list longer than 200 items is cut and the response carries `"truncated": true`.

A few rules worth knowing before scripting against it:

- Locked endpoints fail closed: while Settings is locked, `POST /settings` answers 403 even for an unknown key, and a body mixing `key` with `values` is a 400.
- Grouped writes (`{values:{…}}`, `POST /libraries`, `POST /lock/libraries`) validate everything first and write all or nothing.
- PIN entry (`/lock/unlock`, `/profiles/switch`) shares the TV's persisted lockout: wrong PINs return 403, then 429 with `retryAfterSeconds`.
- A sync preview's `planId` is good once, for ten minutes; reusing or letting it expire gives 410. `keys` on pull must be a list of strings.
- Removing a queue item or download needs an explicit `deleteData` boolean.
- Top-level `/navigate` targets (home, libraries, …) land on that destination's root, not the stack it kept.

Gate keys: N = no gate; S = settings; S:X = settings section X; F:X = feature X; U = unlocked; D = determined from the target setting or route.

### Core and discovery

| Method + path | Body | Gate | Returns |
| --- | --- | --- | --- |
| `GET /` or `GET /ui` | — | N (static only) | Web configuration page; bearer token comes from its pairing URL fragment |
| `GET /status` | — | N | Device name, version, commit, build date, flavor, screen, back stack, active profile and playback |
| `GET /peers` | — | N | Authenticated LAN-discovered CouchGoblin peer names, hosts, ports and web-UI state |
| `POST /play` | `{query}` | N | Playback result |
| `POST /search` | `{query}` | N | Matching titles; locked libraries are omitted |
| `POST /player` | `{command, seconds?, percent?}` | N | Playback state |
| `GET /schema` | — | N | API endpoints, settings, gates, services, screens and sidebar shortcuts |
| `GET /updates` | — | N | Current version, latest sideloaded version and availability |
| `POST /updates/install` | — | S | Downloads and starts installation of the available sideloaded APK |

### Settings

| Method + path | Body | Gate | Returns |
| --- | --- | --- | --- |
| `GET /settings` | — | S | Portable settings with current/default values |
| `POST /settings/get` | `{keys:[...]}` | S | Selected settings and unknown keys |
| `POST /settings` | `{key,value}` or `{values:{key:value}}` | D | Changed setting(s); grouped writes are atomic |
| `GET /settings/export` | — | S | Portable settings-sync document |
| `POST /settings/import` | `{document}` | S + each affected section | Applied and skipped keys |

### PIN lock and settings sync

| Method + path | Body | Gate | Returns |
| --- | --- | --- | --- |
| `GET /lock` | — | N | Lock setup/state, gates, protected libraries when allowed, idle choices |
| `POST /lock/lock` | — | N | New lock state |
| `POST /lock/unlock` | `{pin}` | N | Lock state; incorrect PIN is 403, lockout is 429 |
| `POST /lock/gates` | `{gates:{NAME:boolean}}` | U | New lock state |
| `POST /lock/libraries` | `{libraries:{key:boolean}}` | U | New lock state |
| `POST /lock/idle` | `{minutes}` | U | New lock state |
| `GET /sync` | — | S:SETTINGS_PROFILES_AND_LOCK | Sync config and status, never token |
| `POST /sync/config` | `{provider,baseUrl?,owner,repo,branch?,pathPrefix?,token?}` | S:SETTINGS_PROFILES_AND_LOCK | New sync state |
| `POST /sync/token` | `{token}` | S:SETTINGS_PROFILES_AND_LOCK | New sync state (`hasToken`) |
| `POST /sync/test` | — | S:SETTINGS_PROFILES_AND_LOCK | Connection test result |
| `POST /sync/preview` | — | S:SETTINGS_PROFILES_AND_LOCK | Pull plan, conflicts and blocked keys |
| `POST /sync/pull` | `{planId,keys?}` | S:SETTINGS_PROFILES_AND_LOCK | Applied/blocked result (410 if expired) |
| `POST /sync/push` | — | S:SETTINGS_PROFILES_AND_LOCK | Pushed changes and conflicts |
| `POST /sync/disable` | — | S:SETTINGS_PROFILES_AND_LOCK | New sync state with token removed |
| `GET /backup` | — | S:SETTINGS_PROFILES_AND_LOCK | Settings-only Backup & Sync snapshot (never sign-ins, API keys or the PIN); what the LAN destination reads |

### Connections and media manager

| Method + path | Body | Gate | Returns |
| --- | --- | --- | --- |
| `GET /connections` | — | S:SETTINGS_CONNECTIONS | Configured service URLs and flags, never credentials |
| `POST /connections` | `{service,url,apiKey?,username?,password?}` | S:SETTINGS_CONNECTIONS | Changed connection |
| `POST /connections/remove` | `{service}` | S:SETTINGS_CONNECTIONS | Removed connection state |
| `POST /connections/test` | `{service}` | S:SETTINGS_CONNECTIONS | Connection test result |
| `POST /connections/seerr-import` | — | S:SETTINGS_CONNECTIONS | Imported Sonarr/Radarr connections |
| `POST /calendar` | `{from,to,services?,kinds?,missingOnly?}` | F:CALENDAR | Calendar events (ISO range, maximum 62 days) |
| `GET /arr/queue` | — | F:MEDIA_MANAGER | Sonarr/Radarr queues |
| `POST /arr/queue/remove` | `{service,id,deleteData,blocklist?}` | F:MEDIA_MANAGER + F:DELETE_MEDIA | Queue removal result |
| `GET /downloads/clients` | — | F:MEDIA_MANAGER | Download-client queues and Tautulli activity |
| `POST /downloads/pause` | `{service,id?,paused}` | F:MEDIA_MANAGER | Changed client state |
| `POST /downloads/remove` | `{service,id,deleteData}` | F:MEDIA_MANAGER + F:DELETE_MEDIA | Changed client state; `deleteData` is required |

### Content and navigation

| Method + path | Body | Gate | Returns |
| --- | --- | --- | --- |
| `GET /profiles` | — | N | Profiles and protection state |
| `POST /profiles/switch` | `{id,pin?}` | N | Profile list with active profile changed |
| `GET /libraries` | — | N | Visible libraries in saved order |
| `POST /libraries` | `{hidden?,order?}` | S | Updated libraries |
| `GET /on-deck` | — | N | Continue Watching items |
| `POST /item` | `{key}` | N | Item details |
| `POST /item/watched` | `{key,watched}` | N | Updated watched state |
| `POST /navigate` | `{to,tab?,page?,key?}` | D | New screen; `to` supports `back`, home, libraries, live_tv, downloads, explore, search, settings, requests, calendar, media_manager, server_health, settings_page, library and item |
| `GET /sidebar` | — | N | Pinned and available shortcuts |
| `POST /sidebar` | `{pinned:[ids]}` | S:SETTINGS_APPEARANCE | Updated sidebar |
| `POST /sidebar/pins` | `{order:[libraryKeys]}` | S:SETTINGS_APPEARANCE | Reordered pinned libraries; unavailable keys are retained |
| `POST /sidebar/pin` | `{id}` | S:SETTINGS_APPEARANCE | Updated sidebar |
| `POST /sidebar/unpin` | `{id}` | S:SETTINGS_APPEARANCE | Updated sidebar |

### Diagnostics

| Method + path | Body | Gate | Returns |
| --- | --- | --- | --- |
| `GET /diagnostics` | — | N | App/device/server-health diagnostics |
| `POST /logs` | `{lines?}` | S | Redacted recent logs (default 200, maximum 500) |

### Settings sync example: Forgejo

Use placeholders only, and keep the values local. This follows the normal unlock → configure → token → test → preview → pull flow.

```sh
export COUCHGOBLIN_HOST='DEVICE-LAN-ADDRESS:48650'
export COUCHGOBLIN_TOKEN='DEVICE_REMOTE_CONTROL_TOKEN'
api() { curl --fail-with-body -sS -H "Authorization: Bearer $COUCHGOBLIN_TOKEN" -H 'Content-Type: application/json' -d "$2" "http://$COUCHGOBLIN_HOST$1"; }

api /lock/unlock '{"pin":"DEVICE_PIN"}'
api /sync/config '{"provider":"forgejo","baseUrl":"https://forgejo.example.invalid","owner":"FORGEJO_OWNER","repo":"SETTINGS_REPOSITORY","branch":"main","pathPrefix":"couchgoblin"}'
api /sync/token '{"token":"FORGEJO_ACCESS_TOKEN"}'
api /sync/test '{}'
api /sync/preview '{}'
# Copy planId from the preview response; optionally add "keys":[...] to pull a subset.
api /sync/pull '{"planId":"PREVIEW_PLAN_ID"}'
```

This API is plain HTTP on the LAN and sends its bearer token in the clear; keep it on a trusted network and never expose its port beyond it.

## MCP bridge

Install `uv`, configure a local environment variable, and launch the bridge over stdio:

```sh
# Replace the example token with the token shown on that device.
export COUCHGOBLIN_DEVICES='living_room=192.168.1.50:48650=your-device-token'
uv run tools/plezy-mcp/plezy_mcp.py
```

In an MCP client's server configuration, use command `uv` with arguments `run` and the absolute path to `tools/plezy-mcp/plezy_mcp.py`. Supply `COUCHGOBLIN_DEVICES` through the client's private environment configuration. The server display name is **CouchGoblin**. `PLEZY_DEVICES` remains a legacy environment alias.

Multiple entries are comma-separated `name=host[:port]=token` values. The first device is the default; tools accept an optional `device`. Tools cover status/discovery; schema; settings import/export and atomic updates; PIN lock; settings sync; service connections; calendar, Arr and downloads; profiles, libraries and item state; navigation/sidebar; diagnostics and redacted logs. Ask the connected client to “play Alien on living_room” or “pause the TV”. Discovery does not provide a token; authorize each device in its own settings. Sync push/pull/tests and connection tests allow up to 60 seconds; other requests allow 20 seconds.

## Deep links

New links use **`goblin://`**. The legacy **`plezy://`** scheme remains accepted for existing launchers and automations. Android release and desktop handlers register both; Android debug/harness builds deliberately leave external URL registration to release.

```text
goblin://open
goblin://open?profile=Kids
goblin://play?server=SERVER_ID&id=ITEM_ID
goblin://play?query=Alien
goblin://play?type=movie&tmdb=603
goblin://play?type=show&tvdb=81189&mode=shuffle
goblin://live?channel=4.1&start=live
```

URL-encode parameter values. `profile` may name a profile ID or an unambiguous display name; protected profiles still require their PIN. For shows, `mode=next` is the default. External-player callbacks accept either scheme and preserve the callback URL. The stable launcher content ID prefix remains `plezy_`.

## Artwork

Brand sources are in `tools/brand/`: `couchgoblin.svg`, `couchgoblin-adaptive-foreground.svg`, and `tv-banner.svg`. Regenerate Android and desktop assets with:

```sh
tools/brand/generate.sh
```

The generator requires Python 3, `rsvg-convert` (librsvg) and ImageMagick 7 (`magick`). It renders TV banner densities directly from SVG. Generated images stay as previously committed until that toolchain is available and regeneration succeeds. Apple Icon Composer/layered artwork and alternate icons require a separate artwork pass.

## Project maintenance, credits and license

[CHANGES.md](CHANGES.md) identifies this modified version and its fork changes. [CONTRIBUTING.md](CONTRIBUTING.md) describes development conventions. Report fork-specific problems to the CouchGoblin maintainer; do not send them to upstream Plezy support.

CouchGoblin retains Plezy's original copyright notices and credits edde746 and upstream contributors. Playback, UI and service integrations also depend on the third-party projects listed in the app's Open Source Licenses and `licenses/`. CouchGoblin artwork was supplied for this fork separately from upstream Plezy artwork.

Licensed under **GPL-3.0-only**. See [LICENSE](LICENSE), retained unchanged. The source and notices for redistributed modified builds must accompany distribution as required by that license.

Upstream funding configuration, upstream release publishing and package-submission workflows have been removed from this checkout. The issue-template discussion redirect to upstream has been removed. The read-only CI checks and development tools remain; no remote repository or release destination has been created.
