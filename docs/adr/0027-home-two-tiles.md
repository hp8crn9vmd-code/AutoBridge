# 0027. Home screen: two tiles 2:1 and 1:2, "Layers" pages the large one, ⇄ swaps them

- Status: accepted
- Date: 2026-11-05
- Sources: conversation with the owner 05.11 (like DriveDeck), mockup on the "Headswap Desktop — launcher 4.0" canvas,
  `launcher/HomeScreen.kt`, `launcher/EmbedUi.kt`, `HomeTilesLogic` in `launcher/LauncherLogic.kt`

## Context

The owner wanted a home screen like DriveDeck: two full-height tiles instead of four. Any tile may hold a navigator,
YouTube, music or the clock.

## Decision

- "Layout" in the "Screen" settings: four options in a 2x2 grid. Four tiles with the map on the right or left (as before)
  and two tiles 2:1 or 1:2. With two tiles there is no bottom row.
- What is in the tiles is chosen on the home screen, not in settings. "Layers" on the rail pages the large tile and skips
  what is in the small one. The ⇄ button at the tiles' seam swaps them. With four tiles the small one is always music.
  What exactly "Layers" pages and in which order is chosen in settings since 06.11 (ADR 0030).
- The small tile takes a third of the width, but no wider than 4.4T: on 1920x720 a third was too big.
- YouTube in a tile uses the second embedding slot (`EmbedHost.app`), the same as open apps. Touches go to YouTube: the
  window is the size of the tile, and YouTube's own full-screen mode stretches the video exactly to the tile. Full screen
  is a glass button in the tile's corner, in the same window, without a restart. At first the tile was not clickable,
  like the navigator card. On the stand YouTube then showed its feed in it and collapsed video into the mini-player.

## Alternatives

- Choosing an app per tile on a separate settings page — the owner declined: that is what "Layers" is for.
- "Layers" paging the tile touched last — without a focus highlight it is unclear what will switch.

## Consequences

- There are two embedding slots. Opening another app pushes YouTube out of the tile. Returning home restarts YouTube in
  the tile.
- ⇄ and the glass "Layers" of the strip are drawn at the root, above the live-window layers: otherwise the windows take
  touches within their bounds.
- There is no "video only when parked" restriction: the launcher does not know whether the car is moving.
