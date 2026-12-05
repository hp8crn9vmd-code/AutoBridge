# 0057. Toyota Desay G6SA: after a call, play on MUSIC=1 from the head unit

- Status: accepted
- Date: 2026-11-23
- Sources: h1334 (bZ4X, logs 21.11 and 23.11), `AaBridgeCore.huToyotaDesay`, `onCarlifeMusicControl`

## Context

On a call the Toyota bZ4X (Desay G6SA, channel 21050016) sends MUSIC=0, and the bridge pauses AA (KEYCODE 127). After
the call the phone resumes music itself and the bridge sends MUSIC=1. The head unit is still in call mode and ~50 ms
later answers MUSIC=0, so the bridge presses pause again. Another 1–2 s later the head unit sends MUSIC=1. The bridge
sent play in reply to that only for Mazda G6S and Vezel, so music stayed paused. This head unit sends no
BT_HFP_INDICATION.

## Decision

The `huToyotaDesay` flag by the STATISTIC_INFO channel (21050015 RAV4, 21050016 bZ4X, 21050023 Venza) is wired into the
same branch as Mazda G6S and Vezel: if the bridge set the pause and the head unit sent MUSIC=1, we send KEYCODE 126.
The flag is on for all Toyotas with Desay G6SA: by the project rule a brand workaround covers all its models.

## Alternatives

- Not answering MUSIC=0 with a pause right after a call ends, as done for CN7 (ADR 0044): without an HFP indication from
  the head unit the end of the call is invisible, and the head unit sends MUSIC=1 itself.

## Consequences

h1334test1 with the user: music comes back by itself after a call (confirmed 23.11). The play→pause blink remains; play
arrives 1–2 s after the call. Not tested on RAV4 and Venza.
