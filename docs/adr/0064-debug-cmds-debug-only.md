# 0064. MainActivity debug commands only in debug

- Status: accepted
- Date: 2026-11-24
- Sources: `MainActivity.handleIntent`, `MainActivity.RELEASE_CMDS`

## Context

Audit 24.11.2026: `MainActivity` is exported (LAUNCHER), and the `cmd` extra ran in release without checks. Any app in
the foreground could start the bridge in Wi-Fi B (6 ports on 0.0.0.0), send UDP to any address, send a route to the Car
App host.

## Decision

In release only the `RELEASE_CMDS` allowlist passes (`phone_card_perm`, `wallpaper_pick` — the launcher itself sends
them); everything else under `!BuildConfig.DEBUG` is logged and ignored. Smoke = `initWith(debug)`, the stand and scripts
are unaffected.
Rejected: a separate debug activity: more code, and the stand and scripts send commands to `MainActivity`.
