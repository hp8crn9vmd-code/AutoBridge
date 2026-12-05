# 0051. An app window gets the density at which it is at least 600 dp wide

- Status: accepted. Tested on a VW Bora (Android 17, build 4.3.0-dpi-test2: tile 131 DPI, window 188 DPI, Yandex Pro in
  landscape) and by the owner on the stand (Xiaomi, Android 16) with almost every app
- Date: 2026-11-21
- Sources: h1264 (Yandex Pro as a column; VW Bora, Desay 20082123, Samsung A56, Android 17), Ildar Sadykov's HSD
  (desktop 128 DPI at 720p), `launcher/EmbedRenderPolicy.wideDensity`, `EmbedHost.reconcileInternal`

## Context

Since 4.1.0 on Android 17 displays are created by the shell VirtualDevice host (ADR 0033). On such a display a task is
always full-screen: the multi-window launch of portrait apps (PR #170) does not change the mode, and the system draws an
app with a fixed portrait as a narrow column (`letterboxReason=FIXED_ORIENTATION`). Checked in logs: window mode from
the app and from shell, `set-ignore-orientation-request`, the `OVERRIDE_ANY_ORIENTATION_TO_USER` compat — none help.

In HSD the same app on the same phone opens full screen. The difference is density: there the desktop's short side is
900 dp, ours is 576 dp (ADR 0023). From 600 dp Android 16+ itself ignores the app's fixed orientation, and apps switch
to the tablet layout. A build with a 128 DPI desktop confirmed this.

## Decision

The child display of any app window gets the density `160 · window short side / 610`, but not above the desktop density
and not below 96. Tile 761×501 — 131 DPI, window 1210×720 — 188, 1846×1080 — 283. The desktop itself stays as in
ADR 0023. Yandex Navigator and Yandex Maps windows follow ADR 0050, the assistant window uses the desktop density.

Rejected:
- only for apps portrait by manifest: Yandex Pro does not declare portrait in its manifest (`orientation=-1
  portrait=3/88`), it asks for it in code; build 4.3.0-dpi-test did not recognise it. Owner: do it for everyone,
  otherwise every such app is a separate update;
- density from the desktop height, as in HSD: a tile of the same pixel size on a 720p and a 1080p desktop would stay
  narrower than 600 dp on 1080p.

## Consequences

- In app windows Gboard splits in half (what ADR 0023 avoided); owner: "let it split". Samsung Keyboard does not split.
  The keyboard on the desktop itself is as before.
- App UIs in a tile are 1.5× smaller and more often tablet-style. When a tile is expanded the window density changes;
  how apps cope with that was not tested.
- A window below 366 px on its short side stays under the threshold; a portrait app is a column there.
- It does not help apps that opted out of resizing themselves: `resizeableActivity=false` and
  `PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY=true` in the manifest (Yandex Go, Air China; targetSdk 36). Android 17
  stops honouring the opt-out only at targetSdk 37. On the stand (Android 16) `am compat enable
  OVERRIDE_ANY_ORIENTATION_TO_USER <package>` from shell expanded them; on the Android 17 shell-host display the same
  override for Yandex Pro in a window narrower than 600 dp did not apply; wider than the threshold was not tested. Not
  done.
- On Android 15 and below a fixed portrait cannot be lifted by density; the multi-window launch stays there.
