# 0098. App full screen, an iPhone-like dock instead of the side panel

Status: accepted

## Context

The user showed the iPhone "Phone" app (iOS, a glass bottom tab bar) and asked for: a transparent bottom panel with apps,
switching between apps as on the iPhone; in an open app the panel hides, it is not full width but centred. Mockups
AppBarL/AppBarP.dc.html on the canvas.

## Decision

- In an open app (and the navigator) the window is full screen; the side panel (ADR 0095) is gone.
- At the bottom centre — a thin bar (the iPhone "home" indicator). A tap or a swipe up — a glass dock in the centre:
  "Home", "Phone", "Maps", four apps; the open one — a light capsule and blue colour. Next to it a separate microphone
  circle (ADR 0096). Choosing a tab, switching apps or 6 s without action — the dock hides.
- The dock is static; only its appearance is animated (220 ms): the motion budget of ADR 0097.
- Sizes — `AppDockLogic.geometry` (no wider than 85% of the screen; fits on 800×480 too).

## Consequences

- The bar lies over the app's bottom edge (~1/16 of the short side as the touch height): touches there go to it.
- The panel side setting (`sidebarRight`) no longer affects anything.
- Not tested in a car.
