# 0055. The navigator window gets the desktop density and "Map scale"

- Status: accepted
- Date: 2026-11-21
- Sources: user complaints about a small map and controls after 4.3 (21.11), stand 21.11 (Google Maps in a tile at
  96 DPI), Claude Design mockup "Map scale in a window"; `launcher/EmbedRenderPolicy.geometry`,
  `LauncherSettings.MapScaleCard`; refines ADR 0051

## Context

ADR 0051 gave any app window the density at which it is at least 600 dp wide. Navigators do not need it: they are not
portrait. And the home-screen map tile is narrow (356×596 at 720p), so Google Maps, 2GIS and Waze hit the 96 DPI floor:
labels, buttons and search were half the size of the desktop's.

## Decision

Navigators (`NavigatorPick.KNOWN` and `KNOWN_ZH`) in a window get the desktop density × the "Map scale" step:
Smaller / Auto / Larger / Even larger = ×0.6 / ×0.75 / ×1 / ×1.2; at 720p that is 120 / 150 / 200 / 240 DPI. The mockup
first had ×0.75 / ×1 / ×1.2 / ×1.4; on the stand the owner moved everything one step down: 240 was "too big", 280 not
needed. The setting is the same as for our Car App host (`map_scale:<package>`, per navigator), now visible for the
window too; hidden only for Google via the shadow AA, where Android Auto draws the map. The step changes on the fly,
`resizeChildDisplay`.

Yandex Navigator and Yandex Maps keep the supersampling of ADR 0050: the step multiplies the density with the same
buffer, so buttons and labels change but the map coverage does not.

## Consequences

- A navigator not on the list (for example, OsmAnd) follows ADR 0051 and stays small in a tile.
- One step index means different things in a window and on our Car App host: there "Auto" ≈ 107 DPI from a base of 160.
- A navigator with a fixed portrait would be a column in a window again; none of the known ones is.
