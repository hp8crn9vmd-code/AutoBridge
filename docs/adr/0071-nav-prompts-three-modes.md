# 0071. Navigator prompts: three modes in "Sound and microphone"

- Status: accepted, extends ADR 0060 and 0066
- Date: 2026-11-28
- Sources: user complaints about prompts, Max (it was different in 4.3), `aa/NavChannel.kt`, `dex/DesktopAudioCapture.kt`, `dex/DesktopAudioLoopback.kt`

## Context

Users complain about navigator prompts; Max says it was different in 4.3. In 4.3.0 on the desktop the navigator voice
went in one mix with music into MEDIA; a separate nav mix appeared in 4.3.4 (ADR 0060). The "Navigation prompt channel"
setting (VR/TTS) lived in "For developers".

## Decision

Three modes; the setting moves to "Sound and microphone" → "Navigator prompts" (the owner's decision on 28.11):
1. `VR`: prompts go to the CarLife voice channel; music stops for both the navigator and Alice.
2. `TTS` (default, ADR 0066): music is ducked under the navigator, stopped for Alice.
3. `MIX` ("as in 4.3"): on the desktop the navigator voice is not separated into its own mix but goes with music into
   MEDIA. Alice still stops music.

The `VR`/`TTS` names in prefs do not change.

## Consequences

`MIX` applies only on the desktop and from the next connection: the mode is read when audio capture starts
(`withNav = false` in `DesktopAudioLoopback.open`). In AA projection `MIX` behaves like `TTS`: mixing AA speech into MEDIA
was not done.

Android itself also ducks music on the phone: Yandex Navigator requests GAIN_TRANSIENT_MAY_DUCK audio focus, and Android
lowers the player to 20% in any mode. Without ducking `MIX` works only with "On announcements: change nothing" in
Navigator settings (stand 28.11). The stand now imitates a head unit: speech in VR pauses music, in TTS it ducks it.
