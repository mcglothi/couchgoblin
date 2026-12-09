# CouchGoblin — modified version notice

This repository contains CouchGoblin, a modified version of Plezy by edde746
(https://github.com/edde746/plezy). It is not an official upstream Plezy release.

Android now uses `net.timmcg.couchgoblin` (release) and `net.timmcg.couchgoblin.dev` (debug/harness, CouchGoblin Dev). This is a separate app with a fresh database; there is no migration from the old package. Kotlin packages and namespace remain unchanged.
Original copyright notices and the GPL-3.0-only license in LICENSE are retained.

## Fork changes as of 2026-12-09

- Rebranded user-facing application and package display names to CouchGoblin;
  development launcher labels are CouchGoblin Dev. Internal Kotlin packages,
  Android application IDs and existing storage/protocol identifiers remain stable.
- Added goblin:// as the canonical deep-link scheme, with plezy:// compatibility.
- Added CouchGoblin artwork sources and TV banner generation to the brand pipeline.
  Generated assets require the documented local toolchain.
- Added remote-control HTTP API/MCP, play-by-name and voice requests.
- Extended Seerr discovery, search requests, Ready to Watch and admin request actions.
- Added per-device sidebar library shortcuts, collection sections and sort options.
- Added Base16 palettes/gallery, Plezy Amber default, background effects, and raised
  TV focus with an accent ring/halo; reorganized settings with an inspector.
- Replaced upstream release/download README guidance with fork build/API/MCP docs.
- Removed upstream funding, release publishing and package-update workflows and
  the upstream discussion redirect in the issue-template configuration.

These changes include work preceding this milestone. Feature coverage and platform
validation vary; see README.md and the maintainer's milestone reports. No claim of
upstream endorsement is made. When distributing further modifications, retain this
notice and add the date and description of those modifications.
