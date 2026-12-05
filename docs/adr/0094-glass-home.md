# 0094. The "glass" car home screen: Phone, Maps, four apps and Gemini Live

Status: accepted

## Context

The user asked to redo the car screen: only "Phone", "Maps", four apps of choice and a Gemini Live widget; everything on
frosted glass, moving lightly, the reflection colour on the glass changing quietly. The mockups `LauncherP.dc.html`
(portrait 960×1280) and `LauncherL.dc.html` (1280×720) on the Claude Design canvas were approved.

## Decision

- `launcher/GlassHome.kt` is shown full screen while `area == Area.Home`; the ADR 0086 panel stays only in an open app.
  Portrait is a column (clock, Gemini, two large tiles, a row of four), landscape is a left column with the clock and
  Gemini and tiles on the right. Sizes from the mockup: the unit is width/960 in portrait, height/720 in landscape.
- Motion: one `rememberInfiniteTransition` (light travelling around the edge in 28 s, the reflection colour back and
  forth in 20 s, a common phase of 48 s). Values are read only in `drawBehind`/`graphicsLayer`; the screen does not
  recompose every frame. With animations off (`LauncherModel.animations`) — the same look without motion.
- The glass is drawn by ourselves, without `blur`: on the head unit's virtual display RenderEffect blur is expensive and
  not everywhere (API 31+).
- `AppList.MAX` 6 → 4: the same four on the tiles and the panel. The dialer and the navigator from the list do not go on
  tiles: they have their own large tiles (`GlassHomeLogic.homeApps`). "Phone" opens the default dialer
  (`TelecomManager`) in a window, like an app; if it is not in the catalogue — known packages
  (`GlassHomeLogic.pickDialer`).

## Consequences

- Previously chosen 5th and 6th apps are dropped on read (`AppList.decode` takes the first four).
- Not tested in a car: smoothness on weak head units — look at the log/video after release.
