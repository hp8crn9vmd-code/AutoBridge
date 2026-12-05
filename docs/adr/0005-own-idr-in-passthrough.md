# 0005. In passthrough the phone builds and sends the head unit its own IDR

- Status: accepted (removed in 1.0.2, see 0107)
- Date: 2026-10-27 (PR #115, merged into #116 on 28.10), rework 2026-10-30 (PR #122)
- Sources: PR #115, #116, #122, #82, cases h295, h529, `docs/research/idr-latency.md`, commit 3690d5c

## Context

Honda (Vezel, Civic 11, h295) silently resets its decoder after the reversing camera or the menu and sends no
PAUSE/START. In passthrough AA gives an IDR once a minute, so the screen stays black until the next IDR.

## Decision

The phone decodes the AA stream (`aa/RefDecoder.kt`), every 2 s (`IDR_SPLICE_MS`, `BridgeService.kt:1060`) builds its
own IDR from the latest picture and sends it to the head unit. H.264 decoders reconstruct a frame bit-exactly, so the
phone decoder's picture matches the one on the head unit.

- **Lossless if it fits:** I_PCM / I16x16 without residual (`IdrSplice`), the picture on the head unit is bit-exact.
  If it does not fit into 300 KB — compressed I16x16 (`IdrIntra`, QP from 22 within 18–40, 4 slices in parallel).
  Above `SPLICE_MAX_BYTES = 560_000` (head-unit buffer 600 KiB) — not sent.
- **Drop P + 1:** our IDR is not added to the stream but replaces AA frames. The head unit does not get the AA frame
  with the same picture (the IDR took its place), and one more P-frame before it is dropped (`spliceDrop = 1`): the IDR
  replaces 2 AA frames. Why: the head unit shows frames at a constant rate, and every extra frame adds latency for good.
  Without the drop, up to 5–6 s of lag built up within a minute (`docs/research/idr-latency.md`). H.264 cannot "not
  show" a frame, so room for the IDR is made by dropping. The P-frame after our IDR references only its picture, so the
  stream does not break.
- **The IDR right after its picture:** otherwise the head unit applies the next AA P-frames to a different picture and
  it drifts in motion. While AA sends frames, they are held until the IDR is ready, at most 250 ms
  (`SPLICE_HOLD_MAX_MS`); if late, frames go as they are and the IDR is dropped. On a static picture (a gap in AA frames
  ≥ 200 ms) the IDR is built in the background without holding; a frame arriving meanwhile makes it stale.
- SPS/PPS every other time: Honda after a reset expects them in the frame (h295), Java CarLife head units take only a
  bare IDR.
- On decoder gaps there is a 5 s pause and a retry, not a shutdown until the end of the session (PR #122).
- Disabled by a checkbox in "For developers" (`AaPrefs.ownIdr`, on by default). Dima asked for it: his VW keeps the
  picture after the camera, and our own IDR there is only extra traffic and load.

## Alternatives

- A VideoFocus NATIVE → PROJECTED cycle on tap (PR #82): removed, the picture comes back via our own IDR or the IDR from
  AA (the owner's decision). On a 2021 Civic the cycle dropped USB within the first 5 s.
- A shake on a timer and a "soft PROJECTED" (commit 3690d5c) — did not help.
- Sending the IDR less often — rejected by the owner. The own IDR period is the maximum black-screen time after the
  reversing camera or returning from the head-unit menu: the head unit silently reset its decoder and waits for a key
  frame. Now the screen comes back almost at once, at worst in under 2 s; longer and the user gets nervous and thinks
  everything broke. Traffic (+0.6 Mbit/s) is an acceptable price.
- Experimental VUI, timestamp, slices, a "light" IDR — cleaned out in #116.
- An IDR in addition to AA frames, without the drop (`spliceDrop = 0`, kept only for tests) — accumulates latency.

## Consequences

- Passthrough keeps a second decoder and CPU/GPU work on the phone; heat and frame holding (up to 250 ms every 2 s) are
  the price of the screen after the camera.
- Traffic to the head unit grows: our IDR every 2 s added about +0.6 Mbit/s to the AA stream (measured in a session,
  per the owner). For head units with a USB cap (VW ID, Mazda 20622111, Mobis — 0008, 0009) this is a noticeable share.
  If they start dropping in passthrough, first look at the size of our IDRs in the log ("BRIDGE own IDR #…: N B").
- Our IDR must stay under 560 KB (head-unit buffer 600 KiB), otherwise the frame is skipped and the head unit waits for
  the next one.
