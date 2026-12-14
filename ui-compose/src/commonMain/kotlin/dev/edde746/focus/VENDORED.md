# Vendored: kmp-kit compose-focus 0.1.1

CouchGoblin fork. These sources are https://github.com/edde746/kmp-kit `compose-focus` at tag v0.1.1
(8e2585a4b88f5dbab5e993df2ad60b7dbb550a1e), GPL-3.0 like the rest of the app, built as part of `:ui-compose` in place
of the `dev.edde746:compose-focus` artifact. The package stays `dev.edde746.focus`, so upstream Plezy code that imports
it compiles unchanged.

The fork's edits are marked `// Fork:` (all in Focus.kt):

- `FocusLook.tvRing` / `tvRingColor` / `halo`: on TV every focused element (controls included) draws an accent ring,
  and while the focus glow is on, a two-stroke halo beyond it (PlezyFocus.kt's `plezyFocusLook` sets these).
- `SidebarEntry` / `LocalSidebarEntry`: `RestoreFocus` registers the screen's focus memory as the TV sidebar's Right
  target (opt out with `sidebarEntry = false`).
- `Modifier.focusEntry(entry, current)`: `current`, when shown, wins over the group's remembered child.

To update: diff upstream kmp-kit's compose-focus against the tag above and re-apply the `// Fork:` edits.
