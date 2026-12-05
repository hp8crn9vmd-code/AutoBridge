# 0099. Home screen: sky by time of day, clock and a dock of six apps; Gemini removed

Status: accepted

## Context

After 4.17.0 (ADR 0098) the user asked: at the bottom of the screen only the centre; remove Gemini entirely; the
background changes with the time of day; six apps and nothing more.

## Decision

- Home screen: the sky by minute of day (`GlassHomeLogic.sky`: night, dawn 6:30, day 9–16, sunset 18:30, night from
  20:30, smooth between points; recomputed once a minute together with the clock), the clock with the date and the dock
  at the bottom centre — always visible. The "Phone" and "Maps" tiles and the Gemini widget are gone.
- The dock is the user's six apps (`AppList.MAX` is 6 again), without "Home", "Phone" and "Maps": they can be chosen
  among the six. In an app there is a microphone circle next to the dock (otherwise text cannot be entered without a
  keyboard, ADR 0096).
- The bar in an app is as on the iPhone: a tap — the dock, a swipe up or a long tap — home.
- Gemini removed from the UI; the steering-wheel voice button without Alice is voice input (`VoiceType`).

## Consequences

- Leaving an app for home is only by the bar gesture (or the head unit's "Home" button).
- Not tested in a car.
