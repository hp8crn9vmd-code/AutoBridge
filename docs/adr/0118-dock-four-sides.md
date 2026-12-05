# 0118. The head-unit dock at any of the four edges

Status: accepted (mockup approved by the user: https://claude.ai/artifact/GsF5hBRKSXHQLiHRpHoo9Q)

## Context

The "Panel side: left/right" setting was saved (`LauncherPrefs.sidebarRight`) and read into the model, but no layout used
it: after ADR 0101 the dock is always at the bottom centre. A fake setting (item 5 of the task), while item 8 asks for
four real positions.

## Decision

- `DockSide { LEFT, RIGHT, TOP, BOTTOM }` in `LauncherPrefs.dockSide` (key `dock_side`, BOTTOM by default — as before);
  the old `sidebar_right` key is removed on the first write and not migrated (it did nothing).
- `AppDockLogic.geometry(w, h, t, side)`: left/right the dock is a column, icons shrink until the length is ≤ 92% of the
  height; `thickness` is the strip's width or height.
- `LauncherRoot`: the dock strip and the app area in a Row/Column by edge, inside `Ltr` (the edge is physical in any
  language), the content — `LocaleDir`. App windows, "two windows" and touches follow the area's `areaRect`, so the dock
  is never covered and touch coordinates follow it without extra code.
- Phone: four radio buttons, applied at once (the `listenApps` listener).

## Consequences

- Car check: each position on a wide and on a portrait head unit (an item in `docs/audit/12-qa.md`).
- Tests `AppDockLogicTest`: a vertical dock fits by height, the value is restored.
