# CouchGoblin

CouchGoblin is a Kotlin Multiplatform client for Plex, Jellyfin and Emby, with a remote-first Compose interface for Android TV and NVIDIA Shield. It also runs on Android phones and desktop; the repository retains upstream's native Apple targets.

CouchGoblin is a fork of Plezy by edde746 (https://github.com/edde746/plezy).

This is a modified development version. There is no CouchGoblin public release channel yet. Upstream Plezy downloads are not CouchGoblin builds. Upstream update feeds and service registrations remain inherited; the in-app updater is not a CouchGoblin release channel. Bring your own media server; the app supplies no media.

## Screenshots

Screenshots will be captured from the finished interface:

- **TV Home:** sidebar library shortcuts and media shelves — screenshot pending.
- **Library:** collections, sorting and remote focus — screenshot pending.
- **Settings:** section navigation and setting inspector — screenshot pending.
- **Theme gallery:** Base16 palettes and accent selection — screenshot pending.
- **Requests:** Seerr discovery and request status — screenshot pending.

## Features

The fork adds and develops:

- Seerr movie and TV requests from search, with season/4K selection and a confirmation summary. Recent searches are saved per profile; server failures stay visible with Retry.
- A Ready to Watch shelf for requests that have arrived, with request progress and admin approval/decline controls.
- A local remote-control HTTP API and an MCP bridge for playback, search, navigation and settings, with QR pairing from the Connection row.
- Per-device library shortcuts in the TV sidebar, collections in their own library section, additional sort options, and filter sheets with explicit Apply/Cancel.
- An offline Base16 theme gallery, accent selection and optional background patterns/corner glows. **Plezy Amber** (`plezy-amber`) is the default theme.
- Task-based settings sections, Basic/Advanced visibility (Advanced by default), and a focused-setting inspector.
- Bedroom Shield defaults: focused Home information, medium Home cards, compact libraries, larger sidebar/description text, top-aligned library shortcuts, and episode details on selection.
- Direct Sonarr/Radarr connections with queue progress and release calendars.
- TV focus with a raised fill, accent ring and soft halo. Reduced effects disable expensive decoration; no blur or per-card shadows are needed.
- Voice/play-by-name links and remote requests that resume the copy you were watching.

The upstream foundation includes multi-server browsing, video and music playback, subtitles, audio tracks, downloads, profiles, live TV, watch history integrations and Watch Together. Availability depends on the server and platform. Seerr movie/TV parity and a direct Sonarr/Radarr admin area remain active development work.

## Install a local Android build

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

## Remote-control API

Enable **Settings → Remote, Voice & Casting → Remote Control**, then select **Connection** to scan its QR code or copy the pairing JSON. **Revoke paired remotes** replaces the token. The default port is **48650**; use the port shown in settings if it changes. Each request needs `Authorization: Bearer <token>`.

```sh
# Set these locally; never commit tokens.
export COUCHGOBLIN_HOST='192.168.1.50:48650'
read -r -s COUCHGOBLIN_TOKEN
export COUCHGOBLIN_TOKEN
curl -H "Authorization: Bearer $COUCHGOBLIN_TOKEN" \
  "http://$COUCHGOBLIN_HOST/status"
curl -H "Authorization: Bearer $COUCHGOBLIN_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"query":"Alien"}' "http://$COUCHGOBLIN_HOST/play"
curl -H "Authorization: Bearer $COUCHGOBLIN_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"command":"pause"}' "http://$COUCHGOBLIN_HOST/player"
```

| Endpoint | Purpose |
| --- | --- |
| `GET /status` | Screen, profile and current playback |
| `POST /search` | Search libraries with `{"query":"…"}` |
| `POST /play` | Play by title with `{"query":"…"}` |
| `POST /player` | Pause, play, toggle, stop, seek, volume, next/previous |
| `POST /navigate` | Navigate to a supported route |
| `GET /settings` | Inspect settings and available values |
| `POST /settings` | Change a setting |

See [AppControl.kt](shared/src/commonMain/kotlin/com/edde746/plezy/app/AppControl.kt) and the MCP tools for exact request bodies. This API controls playback and settings over local HTTP; keep it on a trusted network and do not expose its port to the internet.

## MCP bridge

Install `uv`, configure a local environment variable, and launch the bridge over stdio:

```sh
# Replace the example token with the token shown on that device.
export COUCHGOBLIN_DEVICES='living_room=192.168.1.50:48650=your-device-token'
uv run tools/plezy-mcp/plezy_mcp.py
```

In an MCP client's server configuration, use command `uv` with arguments `run` and the absolute path to `tools/plezy-mcp/plezy_mcp.py`. Supply `COUCHGOBLIN_DEVICES` through the client's private environment configuration. The server display name is **CouchGoblin**. `PLEZY_DEVICES` remains a legacy environment alias.

Multiple entries are comma-separated `name=host[:port]=token` values. The first device is the default; tools accept an optional `device`. Tools include device status/discovery, search, play, player controls, navigation and settings. Ask the connected client to “play Alien on living_room” or “pause the TV”. Discovery does not provide a token; authorize each device in its own settings.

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
