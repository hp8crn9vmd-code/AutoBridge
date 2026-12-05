# 0097. Glass motion at ~8 steps per second, the in-app panel is static

Status: accepted

## Context

After 4.14–4.16 (ADR 0094–0096) the user reported: the connection, the apps and the picture got worse. There is no log.
The main suspect is the glass animation: `rememberInfiniteTransition` redrew the whole home screen and the glass panel
over apps every frame (60 per second). The car screen is video from a virtual display: a static picture costs almost
nothing to encode, while one changing every frame (gradients over the whole area) keeps the encoder and the cable at the
limit.

## Decision

- Glass time moves in steps of `GlassHomeLogic.TICK_MS` = 125 ms (~8 changes per second) instead of every frame.
- The panel in an open app does not move at all (`rememberGlassTime(live = false)`); the microphone pulses only while
  listening.
- With animations off — as before, a still frame.

## Consequences

- Motion on the home screen is slightly less smooth; the load is several times lower.
- The cause is not confirmed by a log: if 4.16.1 does not bring back the old quality, the next suspect is IME `HIDE`
  (ADR 0096) — look at the `DESKTOP IME` log and compare with 4.13.0.
