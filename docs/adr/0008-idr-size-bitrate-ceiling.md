# 0008. The bitrate cap by IDR size is enabled per head-unit channel

- Status: accepted
- Date: 2026-10-17 (PR #56), through 2026-10-30 (PR #113, #119)
- Sources: PR #56, #66, #72, #89, #113, #119, cases h196, h242, `CarLifeSession.kt:912-930`, `:1452`, `aa/IdrBitrateCeiling.kt`, `aa/AaBridge.kt:682-690`, `:2658`

## Context

VW ID (h196 and others) drops USB after an IDR of about 600 KiB or more. Hyundai Tucson (Mobis CCNC, h242) does the same
after an IDR above 600 KB. IDR size on a moving map grows every second; the bitrate cannot be chosen in advance.

## Decision

Feedback on IDR size after the frame is sent, only on listed head units:

- VW ID: start at 2 Mbit/s, IDR > 450 KB (`VW_20082138_IDR_LIMIT`, `CarLifeSession.kt:1452`) — cap ×0.75, not below
  1.5 Mbit/s, at most once per second. Enabled on channel 20082138 (except "VW BT 1420": it runs 8 Mbit/s without
  drops), on the pair 20082128 + "VW BT 9491" (`VW_ID_IDR_LIMIT_HUS`) and by the ID. UNYX preset.
- Mobis NX4C: IDR > 300 KB — ×0.7; 5 IDRs in a row < 150 KB — ×1.15 (`IdrBitrateCeiling.kt`).
- Mazda 20622111: a fixed 1.5 Mbit/s cap (`MAZDA_20622111_CEILING_BPS`) so the IDR is smaller.

## Alternatives

- A whitelist of VW BT names (the first version, PR #56/#66) — does not scale, replaced by the channel in #113 (0006).
- One fixed bitrate for everyone — no: each head unit behaves differently (an example for 0006). Where a fixed one was
  enough, it is used (Mazda 20622111).

## Consequences

- The 450/300 KB thresholds and the factors were tuned from logs of specific head units; a new head unit needs a log
  with IDR sizes. For the future — self-tuning or a setting in "For developers" (plan
  `docs/plans/adaptive-idr-ceiling.md`).
- In passthrough (0004) the bitrate is not adjustable, the cap does not work there; the protection is skipping our own
  IDR > 560 KB (0005).
- A new VW with the same symptom is added by a "channel + name" pair, not by name only.
