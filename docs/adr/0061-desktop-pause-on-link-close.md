# 0061. Desktop: pause the player as soon as the session drops

- Status: accepted
- Date: 2026-11-24
- Sources: h1407 (Skoda CNS3, Wi-Fi), h1408 (Hyundai CN7, USB), h1406; `DesktopMusicPlayback.linkClosed`,
  `DesktopMusicUsbLink.pauseOnClose`

## Context

On the desktop music reaches the head unit through our capture. When the session drops, the capture is released and the
player plays through the phone speaker. The Vezel sends MUSIC=0 ~1 s before switching off, and the player pauses. Skoda
CNS3 and CN7 do not. Over USB the pause was set only on USB detach, ~3 s after the read error (h1408). Over Wi-Fi there
was no pause at all; music stopped only when AA closed after 8 s (h1407).

## Decision

The pause is set when the session closes, before the capture is released. Conditions: the link was ready (there were
frames), audio capture was running, it is not a Stop. Works over Wi-Fi (tcp6) too. The pause is the same as on detach:
one chosen local media session, play on reconnect. On physical USB the pause on close is set only if the track can be
resumed later. Otherwise detach decides, as before.

## Alternatives

- Waiting for USB detach, as before. Samsung has read errors with the cable in the socket, and a retry comes 0.5 s later.
  But music goes to the speaker right after the capture is released anyway, so waiting did not save it.

## Consequences

On a short reconnect (Samsung, Wi-Fi re-arm) music briefly pauses and resumes by itself. The pause is asynchronous; a
fraction-of-a-second tail in the speaker is possible. Not tested in a car or on the stand.
