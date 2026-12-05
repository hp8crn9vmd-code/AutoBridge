# 0063. New Year look: presets, garland, countdown in the clock tile

- Status: accepted
- Date: 2026-11-24
- Sources: `launcher/GarlandLogic`, `launcher/GarlandUi`, `launcher/NewYearLogic`, `launcher/EmbedUi.ClockFace`, `launcher/LauncherSettings.PresetsCard`

## Decision

- The garland is tied to festive sets ("Christmas tree", "New Year"), not to dates. Owner: a preset without a holiday
  ("As before") has no garland. Pref `garland`.
- The garland colour is derived from the current palette's accent; there is no separate preset. The owner declined
  "Winter night".
- The countdown to New Year (31.12, 23:00–24:00) is only in the clock tile, not on the rail: the owner removed it from
  the rail.
- The greeting stays 01–05.01 together with the clock in the same tile, independent of the colour set.
- "Presets" took the place of the hint on the "Colours" page: there is no more free room, and the hint was the last row
  there.
- The festive presets set their own wallpapers "Christmas tree" and "Road" (generated with fal.ai; the owner chose the
  tree and a winter road). They replace the "No wallpaper" tile while a festive preset is active (pref
  `festive_preset`). Owner: "drop the lights; with Christmas tree — the tree, with New Year — the road".
- "New Year" is a red accent on a dark burgundy background, so as not to repeat the green "Christmas tree". A green
  accent was tried — owner: "it has to be red".

## Consequences

The garland only in landscape with the status bar visible. It has a gap above the notification stripe. The time for
checking the countdown is overridden only by a debug intent (`--es now`).
