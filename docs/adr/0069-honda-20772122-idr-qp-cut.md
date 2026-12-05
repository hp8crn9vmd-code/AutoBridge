# 0069. Honda XR-V 20772122: a large IDR is not sent to the head unit, minimum I-frame QP, a learned cap

- Status: accepted
- Date: 2026-11-28
- Sources: h1235, `IdrSizeGuard`, `AaBridgeCore.hondaIdrGuard`, `AaTranscoder` (`iqpmin`), ADR 0056

## Context

ADR 0056 (a 6 Mbit/s cap, the cap cut on IDR > 450 KB) did not close the drop. At the 3 Mbit/s floor the Yandex
Navigator map still gave IDRs of 588–622 KiB → EIO after ~0.7 s, reconnect, and the cap started again at 6 Mbit/s.
Lowering the bitrate cap does not hold the IDR size: on a complex picture the encoder inflates the I-frame regardless of
the bitrate.

## Decision

On top of ADR 0056, only for `huHonda20772122`:

- **An IDR > 580 KB is never sent to the head unit** (`IdrSizeGuard`): a new IDR is requested, P-frames without a
  reference IDR are dropped until an I-frame that fits arrives. 580 KB is a margin below the ~600 KiB drop threshold.
- **`KEY_VIDEO_QP_I_MIN = 30`** on the encoder (API 31+) so the I-frame does not inflate on a complex map. The vendor
  key is set only on the first configure attempt; its refusal does not break the level ladder.
- **Bitrate floor 3 → 1.5 Mbit/s**: since a large IDR is now cut hard, the floor can go lower without risking a drop.
- **The learned cap lives until the process ends** (`hondaLearnedCeilingBps`): after a reconnect we do not start at
  6 Mbit/s again but remember how far down we went.

## Alternatives

- An even lower floor without a hard IDR cut — the picture gets blurry, and the I-frame still jumps above the threshold.
- QP only without a hard limit — the vendor may not accept the key (API < 31 or the encoder ignores it), no guarantee.
- Cutting P-frames too: they reach 542 KB, but in the 28.11 log they caused no drops; not touched for now.

## Consequences

28.11 test2 log (a long drive with Navigator): IDR ≤ 91 KB (was 540–620 KiB on 4.3.4), the 580 KB threshold was not even
needed, no EIO in the visible window. But `wireless.log` has another 6 read-EIO drops that day with truncated context
(the log is cut to a 4 MiB tail) — the cause is not established; "the drop is closed" cannot be proven.
Future risk: the cut applies only to IDRs, P-frames up to 542 KB pass; if the head unit limits any frame, that is the
next EIO candidate.
