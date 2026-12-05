# 0101. An Apple-like dock always at the bottom, "two windows", no motion; Gemini Live removed

Status: accepted

## Context

The user (5.0.0): remove Gemini; what matters is speed, reliability, economy. Six icons — "Phone", "Maps" and four apps
of choice — and a "two apps / one" button; everything in the dock. A dock like Apple's: icons only, no captions, always
visible — on the home screen and in apps; no side panel and no "Back".

## Decision

- The screen root: the sky by time of day (ADR 0099), static, the area at the top, the dock strip at the bottom. The app
  window takes the area above the dock: the dock does not cover it and does not intercept touches at the edge.
- The dock (`Dock`): app icons 1:1, a dot under the open one, a separator, a "two windows" button and the voice input
  microphone (only in an app: there is no keyboard, ADR 0096). Nothing moves except an icon shrinking on press.
- "Two windows" (`LauncherModel.split`, prefs `split`): the navigator on the left, the app on the right
  (`AppDockLogic.split`), when enabled and both windows exist; otherwise one window over the whole area.
- `AppList.MAX` = 4 ("Phone" and "Maps" are permanent). Gemini Live (ADR 0100) removed together with OkHttp: a smaller
  APK, no background connections at all.
- There is no glass motion on the home screen any more: a static screen costs almost nothing to encode.

## Consequences

- Going home is by the head unit's "Home" button; there is no "Home" in the dock, at the user's request.
- Not tested in a car: "two windows" resize the navigator and app windows on the fly.
