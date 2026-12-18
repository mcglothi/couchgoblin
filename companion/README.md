# CouchGoblin Companion

One phone can keep a list of TVs. Pick a room to open the configuration page served by that TV, change a setting, save and return to **My TVs**. Each phone keeps its own room names. Renaming a card on the phone leaves the TV's advertised Device Name alone.

## Try it on a trusted home network

1. On the TV, enable Remote Control and Web Configuration in Settings. Use the web configuration pairing code for that TV.
2. On the phone, add a TV using the pairing link. Give it a recognizable name such as **Cinema**.
3. Confirm the device shown by the editor before making changes. Save within the web editor before leaving it.
4. Add a second room. Pin a setting on one TV and reopen both to check that the other TV's pins are unchanged.

The phone must be able to reach the TV locally. A sleeping TV, guest Wi-Fi isolation, a changed address or a disabled web server can prevent access. Re-pair after an address or token change. If you lose a phone, regenerate the token on the TV. Forgetting a TV locally does not revoke credentials on other clients.

### Privacy and limits

This prototype follows the existing LAN protocol. HTTP traffic is unencrypted. Use it only on a trusted network and never expose the TV port to the internet. A pairing link is a credential. Avoid sharing it in messages, logs or screenshots. The device list should retain only the room name and origin. The web editor keeps its bearer token in browser storage scoped to that origin. The TV can still require an unlock on each new browser session.

A host and port identify a network location, not a verified device. A reassigned address can serve different content. Reserve TV addresses while testing. Authenticated transport and a stable TV identity are prerequisites for broader deployment.

## TV compatibility

The phone opens the TV's own web UI in a top-level browser view. This keeps feature support aligned with the installed TV build. It also means a TV platform must implement the pairing and web configuration contract before it can be managed.

| Target | Current scope |
| --- | --- |
| Android TV | Existing CouchGoblin web configuration host. Verify physical pairing before release. |
| Apple TV | The Apple web configuration provider currently returns no page. Needs a reachable server and platform-specific integration. |
| Roku | No integration verified. Confirm platform capabilities before choosing a local endpoint or a paired relay. |

The initial link format is `http://<private IPv4>:<port>/#t=<token>`. The token travels in the fragment. The web page consumes it, removes the fragment and sends authenticated API requests to the TV. Reopening a saved TV loads the bare origin. Each device needs separate browser storage and the port matters, even for two TVs with the same host. Avoid switching to a second device inside the nested editor. Use **My TVs** to switch. Bulk edits and cross-platform design transfers are future work.

## Local two-TV check

Run `python3 companion/tests/two_tvs.py` from the repository root. This binds only to loopback and serves the real editor with synthetic status, settings and pin endpoints. Android Emulator can use the two printed links. No TV or real credentials are needed.

With Playwright and Chromium available, run `node companion/tests/switch.cjs` in another terminal. The test opens a fresh phone-sized browser context, pairs two origins, changes a pin in Cinema, reopens both without fragments and checks storage isolation. Set `PW` to the local playwright-core module and `CH` to a Chromium executable if needed. This checks browser behavior separately from native WebView integration. Stop the mock server with Ctrl-C.

## Build from source

These standalone prototypes do not change the TV build. Run the commands from the repository root. The Android project requires SDK 36 and the repository Gradle wrapper. The iOS project requires Xcode, XcodeGen and an iOS 17 or newer target.

### Android

```sh
./gradlew -p companion/android testDebugUnitTest assembleDebug
```

Open the project in Android Studio or use the debug APK from `companion/android/build/outputs/apk/debug/`. Android currently accepts pasted pairing links. Use a QR reader that lets you copy the link without navigating to it. If you open the link in an external browser, the editor immediately removes the pairing fragment from its address bar.

### iPhone and iPad

```sh
cd companion/ios
swiftc Sources/Pairing.swift Tests/main.swift -o /tmp/cg-pair-check
/tmp/cg-pair-check
xcodegen generate
open Companion.xcodeproj
```

Choose the Companion scheme and a simulator or development team. Paste the link or scan with a supported camera. The simulator has no camera. The iOS browser uses one persistent website data store per saved room.

### Before shipping

- Verify scan, pairing, unlock, save, close, reopen and forget on physical phones with two TV servers.
- Check that a powered-off TV can be forgotten. Confirm the second room still works.
- Test rotation, larger text, screen readers and interrupted Wi-Fi. Check dark and light TV themes.
- Review the local transport and the browser storage model before distributing. Avoid entering credentials if the device shown in the editor differs from the intended TV.
