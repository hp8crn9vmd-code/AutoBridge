# 0028. "Hints on the cluster": each navigator has its own choice between car mode and a window

- Status: accepted
- Date: 2026-11-05
- Sources: ticket h800 (beta7: Yandex Maps asks for Plus, in beta5 it worked without it), conversation with the owner
  05.11, mockup on the "Headswap Desktop — launcher 4.0" canvas (page "h800 · Hints on the cluster"),
  `launcher/LauncherSettings.kt`, `NavigatorPick` in `launcher/LauncherLogic.kt`, `EmbedHost.carTargetFor`

## Context

Since beta7 a Car App Library navigator opens its car part on our host (ADR 0021): it gives hints to the cluster.
Yandex's car part works only with Plus. Yandex Maps without a subscription shows "no Yandex Plus", while in beta5 it
opened as a window of the phone version and worked. Google Maps gives hints through the shadow AA, which starts Android
Auto on the phone.

## Decision

- A "Hints on the cluster" switch in the "Navigator" settings, with its own value per navigator (`nav_hints:<pkg>`).
- On: Yandex and 2GIS — the car part on our host, Google Maps — the shadow AA. Off: the navigator as a window, as on the
  phone. No subscription, AA is not started.
- Off by default for all navigators (owner): a window works without a subscription and without AA, as in beta5. Car mode
  and the shadow AA are enabled by the user.
- For Google Maps with hints on there is a text hint at the bottom: how to restart the head-unit server in the AA
  settings on the phone. A button on the head unit did not work: the app window takes only apps with a launcher icon,
  and the AA settings have none (stand 05.11).
- "Restart navigator" flashes in the accent after a touch: otherwise a short tap is invisible.
- "Map scale" became a one-row stepper so the section fits five rows without scrolling.

## Alternatives

- Falling back to a window when the car part writes "no Plus" — the "no subscription" screen cannot be told from a
  working template.
- One shared setting for all navigators — Google and Yandex have different reasons to turn it off.

## Consequences

- The shadow AA starts with the desktop only when hints are on for the saved navigator. The launcher applies a navigator
  or setting change itself (`LauncherModel.applyShadowNav`).
