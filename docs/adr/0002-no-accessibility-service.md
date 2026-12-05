# 0002. No accessibility service: the user enables the head-unit server by hand

- Status: accepted
- Date: 2026-10-24 (2.6.0)
- Sources: PR #108, #109, #118, `docs/aa-headunit.md` §10 (auto start removed 2026-10-24)

## Context

Previously a dedicated service (autosrv) pressed "⋮ → Stop/Start head unit server" in AA by itself. For that the user
had to unlock the screen, lift "restricted settings" and grant accessibility. Server 5277 is one-shot (0003): closing
any session kills it, so the service had to restart it after every session.

The deciding factor was not technical but adoption: users did not want to give the app accessibility rights, and it
put them off installing.

## Decision

The service was removed (PR #108). The manifest keeps only `BridgeService` (`AndroidManifest.xml:124`); there is no
accessibility service. The user enables the head-unit server in AA once by hand. Changing the video mode or DPI does not
close a warm AA session. The "Stop" button was removed from the home screen (PR #118). Upgrading users get a one-time
explanation dialog (PR #109).

## Alternatives

- Bring the service back behind a switch: buried on 26.10, because the `<service>` stays in the manifest anyway.
- A separate flavor APK with the service: not done.
- A hotspot or LocalOnlyHotspot to heal a silent 5277: on 24.10 the owner said to fix the USB side instead.

## Consequences

- If the head-unit server dies, nobody restarts it; the app only reports it (0003).
- No feature may be added that needs accessibility again.
