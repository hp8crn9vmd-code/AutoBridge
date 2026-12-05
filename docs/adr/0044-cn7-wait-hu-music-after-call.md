# 0044. Hyundai CN7: after a call the head unit itself restores audio

- Status: accepted
- Date: 2026-11-17
- Sources: h1049 (Elantra CN7, logs 10.11 and 17.11), `AaBridge.kt` (`cn7CallHold`, `onHuBtHfpIndication`)

## Context

On a call the CN7 sends MUSIC=0 and switches to HFP. The phone's player plays again after the call, and 0.1 s later the
bridge itself sent MEDIA INIT + MUSIC=1 while the head unit had not finished with the call. After that the head unit
stayed on BT Audio and there was no sound. When the bridge kept quiet, the head unit sent MUSIC=1 itself after 0.8 s.

## Decision

Under `huHyundaiCn7` in desktop mode the bridge reads `BT_HFP_INDICATION` (f1: 1 incoming, 2 outgoing, 3 talking,
4 ended). During a call and for 5 s after it the bridge does not resume MEDIA itself; it waits for MUSIC=1 from the head
unit. If none comes — as before. Tested by user h1049 on h1049test1.

## Consequences

Audio comes back about a second after a call. If the head unit sends no MUSIC=1, audio returns after 5 s.
