# 0030. What "Layers" pages is chosen in the "Screen" settings: built-in views and any apps

- Status: accepted
- Date: 2026-11-06
- Sources: conversation with the owner 06.11, mockup on the "Headswap Desktop — launcher 4.0" canvas (SettingsHomeLayout,
  SettingsHomeLayers), `launcher/HomeTilesLogic.kt` (`Layer`, `LayerList`, `HomeTilesLogic`), `launcher/LayersUi.kt`

## Context

"Layers" on the rail paged a fixed list: navigator, YouTube, music (only with two tiles), clock. The owner wanted the
button to page apps of their choice.

## Decision

- A "Layers" block (icon and caption) in the "Screen" section, under "Layout". It is reached by scrolling. "Layout" was
  shrunk to 0.87 of the height so the "Layers" header peeks from below and it is clear there is more.
- The choice works like the home screen's bottom bar: a row of icons and "+", up to 5 items (was 4; the owner asked for
  a fifth on 29.11). Only the cross in the icon's corner removes; tapping the icon itself does nothing. The last layer
  cannot be removed.
- "+" opens the app picker (the same screen as the bottom bar's "+"). First the removed built-in views — navigator,
  music, clock — then installed apps, except those already chosen and the navigator.
- An app layer goes into the app tile (formerly the YouTube tile) — in the same embedded window, with "Expand". YouTube
  is now an ordinary app layer. A layer is stored by package; the launch key comes from the catalogue.
- Default layers: navigator, YouTube, music, clock — without setup everything pages as before.

## Alternatives

- Shrinking "Layout" to three rows and putting "Layers" under it without scrolling, with order numbers and a "round
  robin" caption — the owner declined: the layout must stay as it was.
- Choosing only among the four built-in views — the owner declined: "+" must offer any app on the phone.

## Consequences

- There is one app window (slot `EmbedHost.app`): one app tile on screen. While an app is in the small tile, "Layers"
  skips app layers. Paging between two apps restarts the outgoing one.
- The navigator is never an app layer: its package lives in its own window.
- "Screen" scrolls for the first time. If the head unit's touch (DOWN/UP with a delay) cannot drag the list, a down
  button will be needed.
