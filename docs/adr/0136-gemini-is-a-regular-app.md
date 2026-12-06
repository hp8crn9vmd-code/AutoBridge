# 0136. Gemini is a regular app: no special handling

Status: accepted (supersedes 0035 and 0095)

## Context

AutoBridge carried Gemini-specific code: without Yandex the voice button pressed KEYCODE_VOICE_ASSIST so Gemini answered
on the phone screen (0035), YouTube Music that Gemini opened was closed and replaced by the chosen player, Google app
tasks were closed before a launch, the assistant pill had Gemini colours and a star, the Google hands-free activity was
allowed to launch without CATEGORY_LAUNCHER, and the app chooser said "Gemini is always there". The user asked (December
2026) to remove everything related to Gemini and have it work like any other chosen app.

## Decision

- Gemini (the Gemini app or the Google app) is chosen, shown and launched in a car window exactly like any other app from
  the launch list. No component of the Google app is an "assistant launch" any more; only Yandex Alice is.
- The voice button: Yandex with Alice installed opens Alice as before; without it the button is voice typing into the
  window on screen (`VoiceType`, ADR 0096/0133). It no longer presses the phone's assistant key.
- Removed: the YouTube Music interception, closing Google app / Maps / YouTube Music tasks before a question,
  `DesktopKeys.injectKey`, the Gemini pill style and icon, the Gemini strings.
- Kept, because they are not Gemini-specific: parsing Google Maps directions links in the route catcher (any app can
  open one), capturing ASSISTANT-usage audio for Alice.

## Consequences

- A driver without Yandex who used the voice button to talk to Gemini now gets voice typing; to use Gemini they add it
  to the car screen apps and open it like any app.
