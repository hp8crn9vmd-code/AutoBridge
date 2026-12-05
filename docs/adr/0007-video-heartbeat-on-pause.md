# 0007. VIDEO_HEARTBEAT on PAUSE: an empty message every 100 ms

- Status: accepted
- Date: 2026-10-14 (approximately, PR #2, #18), reworked through 2026-10-30 (PR #123)
- Sources: PR #2, #18, #37, #67, #68, #69, #72, #96, #123, cases h93, h222, h224, h425, h625, h211, `CarLifeSession.kt:1259-1303`, `:1463`

## Context

The head unit closes USB 3.6–6 s after `VIDEO_ENCODER_PAUSE`: VW 20082120/22/34 (h93, h222, h224), CNS2 Delphi (h425),
Skoda 21290002 (h625), VW BT 1420 over the air, Desay G6S over the air (h211). Baidu sends `VIDEO_HEARTBEAT` during a
pause.

## Decision

On PAUSE `VIDEO_HEARTBEAT` (0x20002, length 0) is sent at once and then every 100 ms (`PAUSE_HEARTBEAT_MS`,
`CarLifeSession.kt:1463`) — like Baidu's `Recorder.sendEmptyPacketBackground`. Outside a pause, after
`IDLE_HEARTBEAT_MS = 1 s` without frames, the same heartbeat is sent (Delphi, Skoda). Desay G6S over USB keeps the old
empty `VIDEO_DATA` every 2 s, without heartbeat. VW BT 1420 over the air additionally gets START with the encoder's IDR
without waiting for the IDR from AA. Enabled per head unit (0006), see `pauseHeartbeatHu` (`CarLifeSession.kt:1270`).

## Alternatives

- An empty `VIDEO_DATA` instead of heartbeat — on BT 1420 the head unit dropped the session 0.2–0.4 s after START.
- A global keepalive — broke Honda (0006).
- A self-learning heartbeat by head-unit behaviour — postponed until after 3.0.0 (the mhzsajan fork, see 0006).

## Consequences

- A new head unit that drops 3–6 s after PAUSE is added to `pauseHeartbeatHu` by channel, not by a global switch.
- The 100 ms interval comes from Baidu (0010).
