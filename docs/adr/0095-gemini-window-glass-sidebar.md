# 0095. Gemini opens as a window; the in-app panel is a narrow glass capsule

Status: accepted

## Context

After 4.14.0 (ADR 0094) the user reported: Gemini from the home screen does not work, the other apps do. Gemini was
called with the assistant key on a hidden display (ADR 0034); Gemini answers it only with the phone screen on (stand
07.11), and in a car the phone is usually locked. They also asked for a smaller in-app panel with a "Back" button to
the home screen and modern icons.

## Decision

- The Gemini Live widget and the orb on the panel open the Gemini app (`com.google.android.apps.bard`) in a window on the
  car through `openApp`, like any app (`LauncherActions.openGemini`, `GlassHomeLogic.geminiEntry`). The Live button is
  inside the app. No Gemini app — the old assistant key. The steering-wheel voice button did not change.
- The panel: a floating capsule ~1/13 of the screen's short side wide, made of `GlassHome` glass (the same light along
  the edge). At the top "Back" — always to the home screen (before: Back into the app, a double press to the clock).
  Icons are rounded squares; the open app has a light ring and a dot below it. The Gemini orb is at the bottom.

## Consequences

- Back inside the app is no longer sent from the panel; going back through the app's screens uses its own buttons.
- Not tested in a car: whether Gemini opens on the head-unit display (not on the phone) shows in the log line
  `ASSIST Gemini: окно`.
