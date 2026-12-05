# 0063. A player plate over the full-screen navigator

- Status: accepted
- Date: 2026-11-24
- Sources: mockup "Player over the navigator" (Claude Design, stand frames of Yandex Navigator / 2GIS / Google Maps 24.11),
  `launcher/NavPlayerPlateUi.kt`, `NavPlayerPlate` in `LauncherLogic.kt`, `MusicPolling` in `MusicCard.kt`

## Context

On a full-area navigator music cannot be controlled: you have to go home. The owner's reference is a player over the
map, as in a Tesla. The navigator window is a TextureView inside our Compose tree, so the plate is an ordinary Compose
layer above it.

## Decision

- A 476×101 plate (px of the 1280×720 mockup; 340×72 was small on the Vezel, ×2.5 huge, ×1.4 "just right", owner 24.11,
  platetest2; `NavPlayerPlate.SCALE`): cover, title with artist, prev / play / next. A tap on the cover or the title
  opens the player app. Touches outside the plate go to the map.
- Styled by the launcher "Style": "Glass" — the notification shade backing (`homeGlassPanel`), solid — the palette's
  opaque `bar`. `Pal.SURFACE` (white 7%) did not work: on a light Google map text and buttons disappeared (stand 24.11).
  There is no real blur.
- **The driver chooses the place**: a long press, and the plate can be dragged. The place is stored per navigator
  package as fractions of the free travel. There is no fixed place convenient for everyone. Bottom centre has Yandex's
  route plate and Google's sheet. Bottom right Google keeps the car and "where am I" (owner, stand 24.11). By default
  the plate is still bottom right of the left panel (the owner's choice): if it is in the way, the driver drags it.
- Visible only with a player session, fully shown when paused too. An incoming call, Alice, a navigator on our Car App
  host — no plate.
- Polling sessions once a second moved from MusicCard into `MusicPolling()`: before, it ran only while the music card
  was on screen.

## Alternatives

- Right of the left panel at the bottom: covers the car and "where am I" in Google Maps.
- Strictly bottom centre: covers Yandex's route plate and Google's sheet. Suits only 2GIS.
- Blur under the plate (Haze / RenderEffect over TextureView): not tested, postponed.
- Collapsing into a "♪" button after a pause longer than 30 s: in the first version, removed by the owner on 24.11 — on
  a map a collapsed plate looks like an unclear circle, you cannot tell it is a player.

## Consequences

The plate covers a piece of the map where it was placed. On the Car App host (cluster hints) it is absent: templates
have their own layout, combining them was not done. Portrait and the head-unit knob were not tested: the knob cannot
reach the plate's buttons.
