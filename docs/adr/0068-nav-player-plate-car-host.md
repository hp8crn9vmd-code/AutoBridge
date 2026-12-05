# 0068. The player plate on our Car App host too

- Status: accepted, changes the "Consequences" of ADR 0063
- Date: 2026-11-27
- Sources: ticket h1503 (Honda XR-V, Yandex Maps on the Car App host — no music buttons), `launcher/NavPlayerPlateUi.kt`,
  `CarNavPlate` in `launcher/NavHostUi.kt`, `NavPlayerPlate.carOrigin` in `LauncherLogic.kt`

## Context

For Yandex with cluster hints the navigator always runs on our Car App host, and there was no plate there (ADR 0063).
Yandex users never saw it.

## Decision

- On the Car App host the plate exists, but only on the route screen (`CarUi.Nav`). Not on menus, lists and search: it
  would cover them.
- The width is that of the arrival card, everything else in the same proportion, so "Map scale" changes the plate too
  (owner: "it must scale"; on the stand: "make it proportional" — in card units it was narrower and smaller).
- By default on the left above the arrival card (owner: "position above the arrival time"). The navigator does not treat
  the left column of cards as visible map anyway: the plate does not cover the car cursor.
- A dragged position is stored separately for the host (`nav_player_pos:<pkg>@car`): the window and the host have
  different layouts.

## Consequences

Without a route (Yandex's menu) there is no plate on the host. The arrival card height comes from the layout
(`onGloballyPositioned`); in the first frame after it appears the plate may sit in a corner.
