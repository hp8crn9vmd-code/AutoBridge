# 0035. Gemini by voice: the assistant key and a Google Maps catcher

- Status: accepted, complements 0034
- Date: 2026-11-07
- Sources: stand 07.11 (the owner's Xiaomi, Android 16, Yandex removed, Gemini as the default assistant),
  `LauncherActions.voiceOnly`, `PhoneAssistant.watchPhone`, `RouteIntent.googleMapsDir`

## Context

The owner removed Yandex and set Gemini as the default assistant: "implement the same for Gemini".

## Decision

No Yandex, the Google app present — the voice button sends KEYCODE_VOICE_ASSIST through the activation's input gateway
(shell on Xiaomi has no INJECT_EVENTS). Gemini opens through the standard assistant session and answers by voice on a
locked phone. Gemini's voice is USAGE_ASSISTANT, added to the AudioMix capture: over USB it reaches the head unit. The
plate is the same, in Gemini colours.

Route: on "Start navigation to X" Gemini opens Google Maps with a `google.com/maps/dir/...!1d<lon>!2d<lat>` link. The
catcher takes the point and hands it to the tile's navigator (Yandex Navigator). Before the question Maps is closed on
the phone, otherwise the link goes into a live task and the catcher does not see it.

Music: Gemini plays only YouTube Music. Its task from Gemini is closed and the player chosen in Headswap is started (if
none — Yandex Music). The request (the track) is not carried over.

## Alternatives

- Gemini on a hidden display (like Alice), VOICE_SEARCH_HANDS_FREE + moving the plate: with the screen off Google closes
  the session ("Main display is OFF") and does not count our display as a second screen.
- VOICE_SEARCH_HANDS_FREE on the phone screen: "Interaction blocked because it was requested in the start request".
- `cmd voiceinteraction show`: shell has no ACCESS_VOICE_INTERACTION_SERVICE.

## Consequences

Gemini opens Maps and music only on an unlocked phone ("unlock first"); the way out is Smart Lock with the car's
Bluetooth. "Build a route" gives a card without Maps; "Start navigation" works. Yandex Music did not start playing on the
stand after the takeover (a Media3LibraryService refusal); iterating over services was added — not tested. A tap on the
Gemini plate does not close it on the phone. Not tested in a car.
