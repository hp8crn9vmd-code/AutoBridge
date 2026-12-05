# 0032. Without a status bar notifications hang as a notch

- Status: accepted (stand)
- Date: 2026-11-07
- Sources: `launcher/NotificationsUi.kt` (`NotificationsOverlay`, `NotchBody`), `launcher/LauncherRoot.kt` (`StatusBar`), `ui/DevScreen.kt`

## Context

Some VW head units have their own top bar with a clock and icons; ours duplicates it. Users want to hide it, but the
notification tab and shade are attached to the bar's bottom edge, and the gold stripe lies on the bar itself.

## Decision

A "Hide status bar" switch in "For developers", off by default. Without the bar a notch in the panel colour hangs from
the top edge with a gold stripe (while there are unread items). The tab and the shade do not slide from the top but grow
out of the notch and fold back into it (owner: "as if pulled from it"). The stripe is a separate layer pinned in X above
the tiles' seam: inside the growing panel it drifted sideways.

## Alternatives

- A single thin gold line along the top without a plate — no: impossible to hit with a finger in a car, looks like a
  picture artefact.
- The notch hides and the tab slides out separately (the first mockup) — no, the owner disliked the animation.

## Consequences

- The notch is only where the bar would be (home, settings, calls); there is none over app windows.
- In the narrow rail the time lived in the bar — with the bar hidden there is no clock; the head unit shows it.
