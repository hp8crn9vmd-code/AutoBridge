# 0086. Car screen rebuilt: sidebar + one app

Date: 2026-12-04

## Context

The user asked to wipe the car-screen interface completely and rebuild it. They chose to keep connection, video
and activation (which work) and to rebuild only what is drawn on the car screen. Layout: the seven-app sidebar
(ADR 0085) and the open app on the rest of the screen. With no app open there is a large clock. The design was
approved on the canvas, plus two choices: a Back button at the bottom of the sidebar, and a long press on the
open app's icon returns to the clock.

## Decision

- New `CarScreen.kt`: `WithSidebar`/`Sidebar` (six apps, Gemini, Back), `IdleClock`, `CallCard` (incoming and
  ongoing call over everything: name, Answer, End).
- `LauncherRoot` draws only: the sidebar, the area (clock or the window of the open app), `EmbedLayers`,
  `NavHostOverlay`, `AliceVoicePill`, `CallCard`.
- Removed screens and cards: home with its tiles (music, phone, big tile, layers), the rail and bottom rail,
  all apps / picker, car-screen settings, calls, players, notifications, garland, the player plate, the foreign
  launcher, wallpaper. Any `Area` other than Home / App / Navigator falls back to the clock.
- `EmbedLayers`: the navigator and the apps are always full-area; there are no more home-tile windows.
- Kept untouched: `EmbedHost`, the Car App host, the knob, controllers, prefs and the logic files (their tests stay).
