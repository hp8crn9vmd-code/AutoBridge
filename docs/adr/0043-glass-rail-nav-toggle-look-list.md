# 0043. Glass rail, the navigator collapses on a second tap, clock and date in "Look"

- Status: accepted
- Date: 2026-11-17
- Sources: glass rail mockup (owner, 17.11), `LauncherRoot.kt`, `LauncherSettings.kt`

## Context

The solid rail with a gold navigation block is heavy. A second tap on the navigator button only re-checked its task;
there was no way to collapse it. "Look" was split into large cards with thumbnails, and the clock format lived in
"Screen".

## Decision

- A "Panel style" setting (`rail_style`): "Solid" (default) or "Glass". Glass only on the side rail in landscape; in
  portrait it is ignored and the setting row is hidden there.
- In glass the rail is one transparent full-height column: a white gradient, a light edge at the area, no logo glow. The
  gold block is replaced by a round lens (the diameter of a rail button) centred on the bottom row of tiles, with a line
  in the middle of the gap above it. The area on the right is solid `bgSolid`. No blur: the background under the rail is
  static.
- A second tap on the navigator when it is already full screen returns home, like the logo on a non-home screen.
  Re-checking the navigator task on a screen change stays (`LaunchedEffect(area)` in `EmbedUi`).
- "Look" is a list of identical rows with segments on the right; the 12-hour format moved from "Screen" to "Look", next
  to a new date format setting (`date_mdy`): "DD.MM" by default or "MM.DD".

## Alternatives

- Blurring the background under the glass (RenderEffect): expensive for a video stream to the head unit, and the
  background under the rail is static anyway.
- A rail shadow on the area: not done; the solid area on the right reads fine without it.

## Consequences

The head unit's physical NAVI button now also collapses an open navigator. The "Side panel" thumbnails were removed.
