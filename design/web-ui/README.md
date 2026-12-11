# CouchGoblin Web Config — Design System & Wiring Guide

[prototype.html](./prototype.html) is a single-file, offline-ready design prototype for the Android TV / NVIDIA Shield LAN web configuration manager (`shared/src/commonMain/resources/web-config.html`).

- **Zero external dependencies:** Inline CSS + vanilla JS, system font stack, no CDN, no network calls.
- **Brand-matched:** Derived directly from the app's `PLEZY_AMBER` Base16 scheme (`shared/.../theme/base16/Base16Scheme.kt`), the marketing palette (`docs/index.html`), and the CouchGoblin mascot (`docs/brand/icon-512.png`, inlined once as a 144x144 WebP).
- **Accessible & lightweight:** WCAG AA/AAA text contrast, visible `:focus-visible` amber rings, ARIA roles/labels, keyboard navigation (including D-pad arrow keys and `Escape` modal dismissal), and `transform`/`opacity`-only transitions honoring `prefers-reduced-motion`.

---

## 1. Design Tokens (`:root`)

All visual tokens live on `:root` using the `--cg-*` prefix so the production page can adopt the stylesheet wholesale or override tokens dynamically when previewing Base16 themes (`applyTheme()`).

| Token | Value | Source / Role |
|---|---|---|
| `--cg-bg` | `#0d0f13` | `PLEZY_AMBER.base00` / `docs/index.html` canvas background |
| `--cg-panel` | `#14171d` | `PLEZY_AMBER.base01` cards, sidebar, modals |
| `--cg-raise` | `#1b1f27` | `PLEZY_AMBER.base02` elevated buttons, active rows, toasts |
| `--cg-raise-2` | `#222733` | Secondary hover / skeleton / badge fill |
| `--cg-well` | `#0f1217` | Recessed input, diff cell, and well surface |
| `--cg-line` | `#2a3142` | `PLEZY_AMBER.base03` hairlines and card borders |
| `--cg-line-strong` | `#5b6780` | >= 3:1 non-text contrast for form control borders |
| `--cg-fg` | `#e9ecf1` | `PLEZY_AMBER.base05` body text (15.1:1 on panel) |
| `--cg-fg-bright` | `#f2f4f7` | Headings and emphasized labels |
| `--cg-muted` | `#9aa3b2` | `docs/index.html` `--muted` (7.0:1 on panel, 6.5:1 on raise; preferred over `base04` `#7d8696` for AA/AAA legibility) |
| `--cg-accent` | `#f2b544` | `PLEZY_AMBER.base0A` primary CouchGoblin Amber |
| `--cg-accent-hi` | `#f9cf6e` | Amber button highlight gradient stop |
| `--cg-accent-2` | `#f2994a` | `PLEZY_AMBER.base09` warm amber secondary / warning |
| `--cg-accent-soft` | `rgba(242,181,68,.13)` | Active nav, chip, and notice fill |
| `--cg-accent-ring` | `rgba(242,181,68,.44)` | Active border / focus halo |
| `--cg-on-accent` | `#141007` | Dark ink on amber buttons/badges (10.4:1 contrast) |
| `--cg-success` / `-soft` | `#7bd88f` / `rgba(..., .13)` | `PLEZY_AMBER.base0B` online / test OK / saved |
| `--cg-warning` | `#f2994a` | `PLEZY_AMBER.base09` |
| `--cg-danger` / `-soft` | `#ff7b6f` / `rgba(255,107,94,.14)` | Tuned from `base08` (`#ff6b5e`) for 7.1:1 AA contrast on dark surfaces |
| `--cg-info` / `-soft` | `#5ab0ff` / `rgba(..., .13)` | `PLEZY_AMBER.base0D` PIN lock / comparison right column |
| `--cg-r-sm` / `--cg-r` / `--cg-r-lg` / `--cg-r-pill` | `8px` / `14px` / `18px` / `999px` | Corner radii |
| `--cg-sidebar-w` | `256px` | Desktop sidebar width (`@media (min-width: 920px)`) |
| `--cg-font` / `--cg-mono` | System UI / monospace stacks | Offline LAN safe, zero web font downloads |
| `--cg-ease` | `cubic-bezier(.2,.8,.2,1)` | Standard easing curve |

---

## 2. Component Classes (`.cg-*`)

Adopt these class names directly into `shared/src/commonMain/resources/web-config.html`:

- **Shell & Navigation:** `.cg-shell`, `.cg-topbar`, `.cg-topbar-row`, `.cg-brand`, `.cg-mnav`, `.cg-mnav-btn`, `.cg-sidebar`, `.cg-snav`, `.cg-snav-label`, `.cg-snav-btn`, `.cg-cnt` (`.amber`, `.danger`), `.cg-main`, `.cg-skip`.
- **Device Switcher:** `.cg-dev-card`, `.cg-dev-trigger`, `.cg-dev-list`, `.cg-dev-item` (`.active`), `.cg-dev-pill`, `.cg-dot` (`.online`, `.unpaired`, `.offline`).
- **Layout & Surfaces:** `.cg-head`, `.cg-card`, `.cg-card-head`, `.cg-card-title`, `.cg-hero`, `.cg-stat`, `.cg-well`, `.cg-grid`, `.cg-grid-2`, `.cg-grid-3`, `.cg-grid-4`, `.cg-stack`, `.cg-row`, `.cg-row-sb`, `.cg-notice` (`.danger`).
- **Actions & Indicators:** `.cg-btn` (`.cg-btn-primary`, `.cg-btn-ghost`, `.cg-btn-danger`, `.cg-btn-sm`, `.cg-btn-icon`), `.cg-badge` (`.ok`, `.amber`, `.danger`, `.info`), `.cg-chip` (`.active`), `.cg-progress` / `.cg-progress-bar`.
- **Form Controls:** `.cg-field`, `.cg-label`, `.cg-input`, `.cg-input-wrap`, `.cg-input-eye`, `.cg-select`, `.cg-switch` (`role="switch"`, `aria-checked`), `.cg-slider-wrap` / `.cg-slider` / `.cg-slider-val`, `.cg-stepper`, `.cg-list-row`, `.cg-theme-grid` / `.cg-theme-card`, `.cg-swatches` / `.cg-swatch`.
- **Screen-Specific:**
  - Connections: `.cg-svc-icon`, `.cg-svc-res` (`.ok`, `.error`, `.testing`).
  - Settings: `.cg-sec-head`, `.cg-srow` (`.dirty`), `.cg-srow-meta`, `.cg-dirty-bar` (`.open`).
  - Compare: `.cg-diff-row`, `.cg-diff-vals`, `.cg-diff-cell` (`.left`, `.right`).
  - Remote: `.cg-remote-grid`, `.cg-dpad`, `.cg-dp-u`, `.cg-dp-d`, `.cg-dp-l`, `.cg-dp-r`, `.cg-dp-ok`.
  - Backup: `.cg-drop`.
  - Unlock: `.cg-pin-dots`, `.cg-pin-dot` (`.filled`), `.cg-keypad`, `.cg-key`.
- **States & Overlays:** `.cg-skel`, `.cg-spin`, `.cg-empty`, `.cg-modal-bg` / `.cg-modal` (`.open`), `.cg-toasts` / `.cg-toast` (`.show`, `.ok`, `.error`, `.amber`).

---

## 3. Wiring Mock Renderers to the Real Control API

Every screen in `prototype.html` reads from the `API` object and renders via pure HTML-string functions (`renderStatus`, `renderConnections`, etc.). Replace the mock `API` methods with `fetch()` calls against the local Control API (see the root `README.md` Control API table).

### Auth & Base Transport

1. **Pairing token capture:** On boot, parse `#t=<token>` from `location.hash`, persist to `localStorage['couchgoblin.web.token']`, and immediately strip the fragment with `history.replaceState(null, '', location.pathname + location.search)`.
2. **Request helper:** Send `Authorization: Bearer <token>` and `Content-Type: application/json` on every request. Pass all arguments in the JSON body (the embedded Ktor/socket server drops query strings).
3. **Auth / Lock errors:**
   - `401 Unauthorized` -> switch view to `renderPairing` (unpaired state).
   - `403 Forbidden` with lock flag -> call `openModal('unlock')` and retry after `POST /lock/unlock`.
   - `429 Too Many Requests` -> show `retryAfterSeconds` countdown inside `state.pinErr`.

### Screen-by-Screen Endpoint Mapping

| Prototype Function | Control API Endpoint(s) | Notes |
|---|---|---|
| `renderStatus(dev)` | `GET /status`, `GET /connections`, `GET /lock` | Maps `device`, `version`, `screen`, `backStack`, `profile`, `playing` (`title`, `subtitle`, `paused`, `positionSeconds`, `durationSeconds`). Inline playback buttons call `POST /player`. |
| `renderConnections(dev)` | `GET /connections`, `POST /connections`, `POST /connections/test`, `POST /connections/remove`, `POST /connections/seerr-import` | Keys/passwords are **write-only** (`configured: true` never returns secrets). Leave secret inputs blank on save to keep existing credentials, or send new values. `POST /connections/test` returns `{ service, ok, error }`. |
| `renderSettings(dev)` | `GET /settings`, `POST /settings`, `GET /sidebar`, `POST /sidebar` | `GET /settings` returns `{ settings: [{ key, type, value, default, section, allowed?, min?, max? }] }`. Keep edits in `state.drafts[dev.id]` until the sticky `.cg-dirty-bar` commits via `POST /settings` with `{ values: dirtyMap(dev) }` (atomic batch) or per-key `{ key, value }`. Sidebar pin list maps to `POST /sidebar` (`{ pinned: [...] }`). |
| `renderCompare()` | `GET /settings` + `GET /connections` on both devices; `POST /settings` / `POST /connections` on target | Compares values & service URLs between two paired Shields and pushes individual or bulk copies to the target Shield. |
| `renderRemote(dev)` | `POST /player`, `POST /play`, `POST /navigate` | Transport controls send `{ command: "toggle" \| "pause" \| "play" \| "stop" \| "next" \| "previous" \| "seek_by" \| "seek_to" \| "volume", seconds?, percent? }`. Quick-jump chips call `POST /navigate` (`{ to }`). Play-by-name form calls `POST /play` (`{ query }`). |
| `renderBackup(dev)` | `GET /settings/export`, `POST /settings/import`, `GET /backup` | Download triggers `GET /settings/export` (portable JSON without credentials). Upload parses the JSON client-side to build `state.backupPreview` before confirming with `POST /settings/import` (`{ document }`). |
| `renderUpdates(dev)` | `GET /updates` (optional / upcoming) | Displays current vs. latest release and triggers APK download/install progress when the update endpoint is exposed on the Shield. |
| `renderPairing(dev)` & `openModal('unlock')` | `GET /lock`, `POST /lock/lock`, `POST /lock/unlock` | `POST /lock/unlock` takes `{ pin }` (handles 403 wrong PIN and 429 lockout). Pairing stores `{ id, name, host, token }` in `localStorage`. |

### Multi-Device Switcher & "Save to all Shields"

Store a list of paired Shields (`[{ id, name, baseUrl, token }]`) in `localStorage`, defaulting the current origin (`location.origin`) as the active entry. For "Save to all Shields" (`API.saveConnection(..., all=true)` and `API.saveSettings(..., all=true)`), fan out `Promise.allSettled()` across each paired Shield's `baseUrl` with its stored bearer token and report per-device failures via `toast(..., 'error')`. *(Requires the Shield's embedded web server to send `Access-Control-Allow-Origin` + `Authorization` CORS headers for cross-device LAN origins.)*

---

## 4. Previewing States in `prototype.html`

Open `design/web-ui/prototype.html` directly in any browser (`file://`). Use the sidebar/bottom **Preview UI state** pills or hash query parameters:

- `#status`, `#connections`, `#settings`, `#compare`, `#remote`, `#backup`, `#updates`, `#pairing`
- `#connections?testing=1` — shows `ok`, `error`, and `testing` states together
- `#settings?dirty=1` — opens the sticky unsaved-changes bar with dirty rows highlighted
- `#backup?sample=1` — shows the uploaded restore diff preview
- `#status?state=loading` / `?state=empty` / `?state=error` — skeleton, empty, and error states
- `#status?dev=den` / `?dev=basement` — unpaired and offline Shield states
- `#status?modal=unlock` / `?modal=devices` — unlock PIN/password prompt and device switcher modal
