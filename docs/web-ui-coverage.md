# Web configuration coverage audit

This is the source-of-truth audit for PR #18.  `GET /schema` is the machine-readable catalogue of the routes below; `GET /settings` is the catalogue for portable `AppSettings` values.  Secrets are write-only and are intentionally not represented in either response.

| TV settings area / item family | Current API route | Web section | Status / reason if not exposed |
| --- | --- | --- | --- |
| General, Appearance, Video playback, Subtitle styling portable rows | `GET/POST /settings` | Settings | Partial: only portable, backup-supported `AppSettings`; labels/descriptions are not yet a complete TV-row metadata registry. |
| Theme / Base16 resolved appearance | `GET /theme`; `POST /settings` | Settings | Covered for resolved tokens and stored theme selection. |
| Theme gallery, custom-theme colour editor, installed Base16 catalogue | `POST /settings` (raw JSON values) | Settings | Partial: no purpose-built gallery/editor yet. |
| Remote control enablement, name, port, web UI enablement | `POST /settings` | Settings | Covered where included in the portable backup registry. |
| Profiles and PIN lock status / unlock / gates / idle / library locks | `GET /profiles`, `GET/POST /lock*` | Profiles & lock | Partial: profile creation/edit/removal and TV PIN setup remain TV-only. |
| Servers, Plex link flow, account preferences | no server-management route | Servers | TV-only: the API intentionally has no server credential or OAuth/link-flow controller. |
| Connections (Arr, Seerr, monitoring) | `GET/POST /connections*` | Connections | Covered; credentials are write-only. |
| Settings sync and backup snapshot | `/sync*`, `GET /backup`, settings import/export | Backup | Partial: destination editing and restore workflows remain TV-only. |
| Library visibility/order | `GET/POST /libraries` | Not yet rendered | API covered; UI work remains. |
| Sidebar pins | `GET/POST /sidebar*` | Sidebar order when route detected | Covered by API; legacy web UI route probe needs alignment with `/sidebar`. |
| External player, mpv config, keyboard shortcuts, subtitle font import | no dedicated route | — | TV-only: device/file/OS-specific editors. |
| Downloads settings and destinations | `/downloads/*` queue controls plus portable rows | Settings | Partial: download destination editor is TV-only. |
| Voice, casting and OS permissions | portable rows where applicable | Settings | Partial: OS permission prompts must occur on-device. |
| Playback and navigation | `POST /player`, `POST /navigate`, `POST /play` | Remote | Covered for existing commands. |
| Media manager / calendar / download client actions | `/calendar`, `/arr/*`, `/downloads/*` | — | API covered, not yet a purpose-built web surface. |
| Diagnostics / logs | `/diagnostics`, `/logs` | — | API covered, no web panel. |

## TV pages discovered

`SettingsPageId`: Hub, General, Appearance, Video playback, Subtitle styling, Subtitle font, Theme, Custom theme editor, mpv config, External player, Keyboard shortcuts, Logs, Manage libraries, PIN lock, Backup & Sync, Licenses, About, Account preferences.  Some are routing/page containers rather than independent persisted setting rows.

## Security notes

All API routes require the paired-device bearer token.  The API never returns service credentials, sync tokens, app PIN hashes, or PIN values.  The requested second web-session lock (`web_ui_lock`, `/ui/unlock`) is not implemented in this pass; it needs a server-layer session gate and a separately persisted web-password verifier, neither of which should be approximated with HTTP Basic authentication.
