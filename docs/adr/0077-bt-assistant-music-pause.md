# 0077. Audio not through Headswap: the bridge itself pauses music during speech

- Status: accepted
- Date: 2026-11-30
- Sources: the owner's logs of 30.11 (Vezel, Redmi 2510ERA8BG, Android 16, Yandex Music; AA and desktop),
  `aa/AssistantMusicHold.kt`, `AudioDiag.kt`, `launcher/AliceVoice.kt`

## Context

The head unit itself stops music during speech when it sees speech in the CarLife voice channel. That works only while
audio goes through Headswap: in AA with "audio over USB", on the desktop with audio capture. Over Bluetooth the head unit
gets an already-mixed stream: neither the assistant pause nor the "Navigator prompts" modes (ADR 0071) apply. In AA the
player only briefly loses focus while the microphone is open, and the assistant's answer plays as a prompt (MAY_DUCK):
Yandex Music came back ~1 s into the answer. The owner thought the pause worked everywhere.

## Decision

With audio not through Headswap the bridge does what the head unit does, by pausing the phone's player:
- the assistant (AA: the AA microphone; desktop: the Alice/Gemini plate `AliceVoice`) — pause in all prompt modes;
- a navigator prompt in `VR` mode — pause for the phrase; in `TTS` and `MIX` nothing, Android ducks anyway.

The end of speech is detected from the phone's players (AudioPlaybackCallback, CONTENT_TYPE_SPEECH); after 1.5 s of
silence — play. No speech for 8 s after the microphone, or a minute passed — play too. We do not resume if music is
already playing or the head unit is on its own source. Pause and play in AA go as keys through AA; on the desktop through
media sessions (`DesktopMediaControl`). If the AA player resumes by itself mid-answer — pause once more, once; user input
after the pause releases the hold.

## Consequences

A prompt right after an answer delays music until it ends. In `VR` mode on a navigator phrase music is first ducked by
Android for a moment, then stops. A player that does not listen to keys from AA will not stop. Alice triggered by the
wake word without the "Voice" button does not raise the plate — the bridge does not see it.
