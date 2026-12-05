# 0054. Glass and wallpaper in portrait: a bottom glass strip, "Colours and wallpaper" as a separate page

- Status: accepted
- Date: 2026-11-21
- Sources: owner 21.11 ("we forgot about portrait modes"), mockup "Portrait 960×1152 — glass and wallpaper" on the
  "left panel Liquid glass" canvas; `LauncherRoot.BottomRail`, `LauncherSettings` (`SettingsPage.COLORS`); continues ADR 0052

## Context

Portrait had no "Panel style" choice, and "Colours" was a block right inside "Look". Desktop wallpaper lived only on the
landscape "Look › Colours" page, so in portrait it could be neither enabled nor configured. A saved "Glass" already
tinted the tiles and drew wallpaper, while the bottom rail stayed solid.

## Decision

- Portrait "Look" has "Panel style". In "Glass" the bottom rail is one full-width glass strip, navigation is a gold lens
  at the right edge, as in the side glass rail.
- "Colours" in portrait is a separate page again: wallpaper does not fit into the seven rows of "Look". "Look" keeps an
  entry card. Wallpaper thumbnails in portrait follow the screen ratio, to show the 16:9 crop almost to a square.
- Blur is computed from the screen's short side, not the height: in portrait the same slider blurs the same as in
  landscape.
- In "Solid" the wallpaper caption is not dimmed and is written in the accent: "Works only in the "Glass" style". The
  owner did not want an "Enable Glass" button in the card.
- "Reset" on this page resets not only the colour set but also the wallpaper: "No wallpaper", default blur and dimming.
  A custom photo stays in its file and can be chosen again.

## Consequences

The "Colours" block inside portrait "Look" (h921) was removed. The desktop is recoloured by the editable set only on the
"Colours" page, as in landscape.
