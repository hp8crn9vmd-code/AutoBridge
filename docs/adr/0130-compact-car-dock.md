# 0130. Compact car dock with large touch cells, quieter home clock

Status: accepted

## Context

An engineering review and the user found the car dock and its icons too large and the home clock heavy. The user approved
the design boards "Car screen: compact dock and quieter home" (CarDockNowEn / CarDockCompactEn / CarDockTouchEn).

## Decision

- Dock icons are 8% of the screen's short side instead of 11% (57 px instead of 79 px on 1280×720); gap, padding, dot and
  corner radius keep their proportions; the edge margin is `short / 90` instead of `short / 70`. On 1280×720 the dock strip
  goes from 138 px to 100 px, so apps and windows get 38 px more.
- The touch area does not shrink with the icon: each button's touch cell (`Geometry.cellAlong` × `cellAcross`) is the icon
  plus half a gap on each side along the dock and the dock's whole thickness across it (72 × 84 px on 1280×720). The cells
  tile the dock, so there is no dead space between buttons. Same for the left/right dock.
- The home clock is 13% of the short side instead of 18%, the date `short / 42` instead of `short / 32`.

## Consequences

- Not checked in a car: legibility of the smaller icons at arm's length and on low-resolution head units (the icon never
  goes below 28 px, as before).
